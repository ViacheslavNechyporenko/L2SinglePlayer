// Job Objects (plan 4.4): the common kill-on-close Job of "expendable" processes, IsProcessInJob, and the
// decision how a "stateful" process (the server) leaves a Job the launcher itself may be running in.

use std::io;

use serde::Serialize;
use windows::core::BOOL;
use windows::Win32::Foundation::HANDLE;
use windows::Win32::System::JobObjects::{
    AssignProcessToJobObject, CreateJobObjectW, IsProcessInJob, JobObjectBasicProcessIdList,
    JobObjectExtendedLimitInformation, QueryInformationJobObject, SetInformationJobObject, TerminateJobObject,
    JOBOBJECT_EXTENDED_LIMIT_INFORMATION, JOB_OBJECT_LIMIT_BREAKAWAY_OK, JOB_OBJECT_LIMIT_KILL_ON_JOB_CLOSE,
    JOB_OBJECT_LIMIT_SILENT_BREAKAWAY_OK,
};
use windows::Win32::System::Threading::GetCurrentProcess;

use crate::win::OwnedHandle;

/// An anonymous Job whose processes die when its last handle closes (the launcher exits or crashes).
/// The handle is not inheritable, so no child can keep the Job alive.
#[derive(Debug)]
pub struct Job {
    handle: OwnedHandle,
}

impl Job {
    pub fn kill_on_close() -> io::Result<Job> {
        // SAFETY: anonymous Job, default (non-inheritable) security.
        let handle = OwnedHandle::new(unsafe { CreateJobObjectW(None, windows::core::PCWSTR::null())? });
        let mut info = JOBOBJECT_EXTENDED_LIMIT_INFORMATION::default();
        info.BasicLimitInformation.LimitFlags = JOB_OBJECT_LIMIT_KILL_ON_JOB_CLOSE;
        // SAFETY: the structure and its size match JobObjectExtendedLimitInformation.
        unsafe {
            SetInformationJobObject(
                handle.raw(),
                JobObjectExtendedLimitInformation,
                &info as *const _ as *const core::ffi::c_void,
                std::mem::size_of::<JOBOBJECT_EXTENDED_LIMIT_INFORMATION>() as u32,
            )?;
        }
        Ok(Job { handle })
    }

    /// Must happen while the process is still suspended (plan 4.4: no child can be born outside the Job).
    pub fn assign(&self, process: HANDLE) -> io::Result<()> {
        // SAFETY: both handles are valid; the process handle has PROCESS_SET_QUOTA | PROCESS_TERMINATE
        // (CreateProcessW gives PROCESS_ALL_ACCESS).
        unsafe { AssignProcessToJobObject(self.handle.raw(), process)? };
        Ok(())
    }

    pub fn contains(&self, process: HANDLE) -> io::Result<bool> {
        in_job(process, Some(self.handle.raw()))
    }

    /// PIDs of the processes in the Job now.
    pub fn process_ids(&self) -> io::Result<Vec<u32>> {
        #[repr(C)]
        struct IdList {
            assigned: u32,
            listed: u32,
            ids: [usize; 512],
        }
        let mut list = IdList {
            assigned: 0,
            listed: 0,
            ids: [0; 512],
        };
        // SAFETY: IdList has the layout of JOBOBJECT_BASIC_PROCESS_ID_LIST with a longer array.
        unsafe {
            QueryInformationJobObject(
                Some(self.handle.raw()),
                JobObjectBasicProcessIdList,
                &mut list as *mut _ as *mut core::ffi::c_void,
                std::mem::size_of::<IdList>() as u32,
                None,
            )?;
        }
        let count = (list.listed as usize).min(list.ids.len());
        Ok(list.ids[..count].iter().map(|&id| id as u32).collect())
    }

    pub fn terminate(&self, exit_code: u32) -> io::Result<()> {
        // SAFETY: valid Job handle.
        unsafe { TerminateJobObject(self.handle.raw(), exit_code)? };
        Ok(())
    }
}

fn in_job(process: HANDLE, job: Option<HANDLE>) -> io::Result<bool> {
    let mut result = BOOL(0);
    // SAFETY: out-pointer is a valid local.
    unsafe { IsProcessInJob(process, job, &mut result)? };
    Ok(result.as_bool())
}

/// Whether the launcher itself runs inside someone else's Job (terminal, IDE, shell) and what that Job allows.
#[derive(Debug, Clone, Copy, PartialEq, Eq, Serialize)]
#[serde(rename_all = "camelCase")]
pub struct SelfJob {
    pub in_job: bool,
    /// LimitFlags of the outer Job; None when not in a Job or the query was refused.
    pub limit_flags: Option<u32>,
}

pub fn self_job() -> io::Result<SelfJob> {
    // SAFETY: pseudo-handle of the current process.
    let me = unsafe { GetCurrentProcess() };
    let in_job = in_job(me, None)?;
    if !in_job {
        return Ok(SelfJob {
            in_job,
            limit_flags: None,
        });
    }
    let mut info = JOBOBJECT_EXTENDED_LIMIT_INFORMATION::default();
    // SAFETY: a None Job handle means "the Job of the calling process".
    let query = unsafe {
        QueryInformationJobObject(
            None,
            JobObjectExtendedLimitInformation,
            &mut info as *mut _ as *mut core::ffi::c_void,
            std::mem::size_of::<JOBOBJECT_EXTENDED_LIMIT_INFORMATION>() as u32,
            None,
        )
    };
    Ok(SelfJob {
        in_job,
        limit_flags: query.ok().map(|_| info.BasicLimitInformation.LimitFlags.0),
    })
}

/// How a "stateful" process (server) is started so that it outlives the launcher (plan 4.4).
#[derive(Debug, Clone, Copy, PartialEq, Eq, Serialize)]
#[serde(rename_all = "snake_case")]
pub enum ServerJobPlan {
    /// The launcher is not in a Job: a plain start is outside any Job.
    Plain,
    /// The outer Job allows breakaway: start with CREATE_BREAKAWAY_FROM_JOB.
    Breakaway,
    /// The outer Job lets children out by itself (SILENT_BREAKAWAY_OK).
    SilentBreakaway,
    /// The outer Job allows no breakaway: the server stays in it and may die with it — warn the user.
    Inherits,
}

pub fn server_job_plan(me: &SelfJob) -> ServerJobPlan {
    if !me.in_job {
        return ServerJobPlan::Plain;
    }
    match me.limit_flags {
        Some(flags) if flags & JOB_OBJECT_LIMIT_SILENT_BREAKAWAY_OK.0 != 0 => ServerJobPlan::SilentBreakaway,
        Some(flags) if flags & JOB_OBJECT_LIMIT_BREAKAWAY_OK.0 != 0 => ServerJobPlan::Breakaway,
        _ => ServerJobPlan::Inherits,
    }
}

/// Does the plan need CREATE_BREAKAWAY_FROM_JOB? (Passing it without BREAKAWAY_OK fails with access denied.)
pub fn needs_breakaway_flag(plan: ServerJobPlan) -> bool {
    plan == ServerJobPlan::Breakaway
}

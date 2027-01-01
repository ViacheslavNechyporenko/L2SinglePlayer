// Job Objects (plan 4.4, E6 a / c): a process started suspended and assigned before ResumeThread has its child
// in the Job too; closing the Job ends both; a "server" started outside the Job survives the close.

use std::time::Duration;

use super::{have_echo, proto_dir, test_core, wait_until};
use crate::launch::{self, EchoOptions};
use crate::proc::job::{needs_breakaway_flag, self_job, server_job_plan, Job, SelfJob, ServerJobPlan};
use crate::proc::spawn::{self, CmdArgs, SpawnSpec};
use crate::proc::{self as process};

fn echo_spec(core: &crate::launcher_core::Core, name: &str, child: bool) -> SpawnSpec {
    let o = EchoOptions {
        lines: 1,
        child,
        hang: true,
    };
    SpawnSpec {
        program: core.paths.echo.clone(),
        args: CmdArgs::List(launch::echo_args(&o)),
        cwd: proto_dir(),
        env_set: Vec::new(),
        env_remove: Vec::new(),
        stdout: core.paths.run.join(format!("{name}.out.log")),
        stderr: core.paths.run.join(format!("{name}.err.log")),
        breakaway: false,
    }
}

#[test]
fn server_plan_by_outer_job() {
    let none = SelfJob {
        in_job: false,
        limit_flags: None,
    };
    assert_eq!(server_job_plan(&none), ServerJobPlan::Plain);
    let breakaway = SelfJob {
        in_job: true,
        limit_flags: Some(0x0800),
    };
    assert_eq!(server_job_plan(&breakaway), ServerJobPlan::Breakaway);
    assert!(needs_breakaway_flag(ServerJobPlan::Breakaway));
    let silent = SelfJob {
        in_job: true,
        limit_flags: Some(0x1000 | 0x2000),
    };
    assert_eq!(server_job_plan(&silent), ServerJobPlan::SilentBreakaway);
    assert!(!needs_breakaway_flag(ServerJobPlan::SilentBreakaway));
    let closed = SelfJob {
        in_job: true,
        limit_flags: Some(0x2000),
    };
    assert_eq!(server_job_plan(&closed), ServerJobPlan::Inherits);
    let unknown = SelfJob {
        in_job: true,
        limit_flags: None,
    };
    assert_eq!(server_job_plan(&unknown), ServerJobPlan::Inherits);
    let me = self_job().unwrap();
    println!("this test process: {me:?} -> {:?}", server_job_plan(&me));
}

#[test]
fn closing_the_job_ends_parent_and_child_but_not_the_server() {
    let core = test_core("job_close");
    if !have_echo(&core) {
        return;
    }
    let job = Job::kill_on_close().unwrap();
    let mut roots = Vec::new();
    let parent = spawn::spawn(&echo_spec(&core, "in_job", true), Some(&job), &mut |pid| roots.push(pid)).unwrap();
    assert_eq!(roots, vec![parent.pid], "before_resume sees the root");
    assert!(job.contains(parent.process.raw()).unwrap(), "assigned before ResumeThread");

    // The child is born after ResumeThread: it can only be in the Job if its parent was in it already.
    assert!(
        wait_until(Duration::from_secs(10), || job.process_ids().map(|ids| ids.len()).unwrap_or(0) == 2),
        "parent and child in the Job"
    );
    let ids = job.process_ids().unwrap();
    let child = ids.into_iter().find(|&id| id != parent.pid).unwrap();
    let parents = crate::win::process_parents().unwrap();
    assert_eq!(parents.get(&child), Some(&parent.pid), "the second process is the echo child");
    let child_handle = process::open_process(child, false).unwrap();

    // A "stateful" process outside the Job.
    let server = spawn::spawn(&echo_spec(&core, "server", false), None, &mut |_| {}).unwrap();
    assert!(!job.contains(server.process.raw()).unwrap());

    drop(job);
    assert!(process::wait_exit(parent.process.raw(), 5_000), "parent ended with the Job");
    assert!(process::wait_exit(child_handle.raw(), 5_000), "child ended with the Job");
    assert!(!process::wait_exit(server.process.raw(), 1_000), "server-class process survived");
    process::terminate(server.process.raw(), 0).unwrap();
    assert!(process::wait_exit(server.process.raw(), 5_000));
}

#[test]
fn stop_button_ends_the_echo_tree_only() {
    let core = test_core("job_stop_tree");
    if !have_echo(&core) {
        return;
    }
    let o = EchoOptions {
        lines: 2,
        child: true,
        hang: true,
    };
    let id = launch::start_echo(&core, o, "echo").unwrap();
    let other = launch::start_echo(&core, EchoOptions { lines: 1, child: false, hang: true }, "echo").unwrap();
    let job = core.job.as_ref().unwrap();
    // CREATE_NO_WINDOW still gives every console process its own conhost.exe, and it is in the Job too:
    // count only the echo processes.
    let echoes = || -> usize {
        job.process_ids()
            .unwrap_or_default()
            .into_iter()
            .filter(|&pid| {
                process::open_process(pid, false)
                    .and_then(|h| process::image_path(h.raw()))
                    .map(|image| image.to_lowercase().ends_with("fixture-echo.exe"))
                    .unwrap_or(false)
            })
            .count()
    };
    let three = wait_until(Duration::from_secs(10), || echoes() == 3);
    assert!(three, "job: {:?}", job.process_ids());
    launch::stop_process(&core, id).unwrap();
    assert!(wait_until(Duration::from_secs(5), || echoes() == 1));
    assert_eq!(core.with_process(other, |p| p.alive()), Some(true), "the other echo is untouched");
    let row = core.snapshot().processes.into_iter().find(|p| p.id == id).unwrap();
    assert_eq!(row.state, "killed");
    assert!(wait_until(Duration::from_secs(5), || {
        core.snapshot().processes.iter().find(|p| p.id == id).map(|p| p.stdout_lines) == Some(4)
    }), "2 lines of the parent + 2 of the child");
    launch::stop_process(&core, other).unwrap();
}

#[test]
fn command_line_quoting() {
    let mut s = String::new();
    spawn::quote_arg(r"C:\Program Files\x", &mut s);
    assert_eq!(s, r#""C:\Program Files\x""#);
    let mut s = String::new();
    spawn::quote_arg(r#"a"b\"#, &mut s);
    assert_eq!(s, r#""a\"b\\""#);
    let mut s = String::new();
    spawn::quote_arg("", &mut s);
    assert_eq!(s, r#""""#);
    let mut s = String::new();
    spawn::quote_arg(r"C:\dir\", &mut s);
    assert_eq!(s, r"C:\dir\");
    let mut s = String::new();
    spawn::quote_arg(r"C:\a dir\", &mut s);
    assert_eq!(s, r#""C:\a dir\\""#);
    let line = spawn::command_line(std::path::Path::new(r"C:\x.exe"), &CmdArgs::Raw("/d /c \"y\"".into()));
    assert_eq!(line, r#"C:\x.exe /d /c "y""#);
}

#[test]
fn environment_block_changes() {
    std::env::set_var("L2SP_TEST_REMOVE_ME", "1");
    let block = spawn::env_block(&[("L2SP_TEST_SET".into(), "v".into())], &["l2sp_test_remove_me".into()]);
    let text = String::from_utf16(&block).unwrap();
    let vars: Vec<&str> = text.split('\0').filter(|s| !s.is_empty()).collect();
    assert!(vars.contains(&"L2SP_TEST_SET=v"));
    assert!(!vars.iter().any(|v| v.to_uppercase().starts_with("L2SP_TEST_REMOVE_ME=")));
    assert!(block.ends_with(&[0, 0]));
    let mut sorted = vars.clone();
    sorted.sort_by_key(|v| v.split('=').next().unwrap_or("").to_uppercase());
    assert_eq!(vars, sorted);
}

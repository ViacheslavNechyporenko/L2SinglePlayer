// Whether the main repository on GitHub has a newer version of the branch of this folder, and, right before an update of a folder with a
// database of its own, whether that version still knows such a database. Two requests of git leave this computer:
// "git ls-remote", which names one branch, and one "git fetch" of the names of its files, without what is in them, into a repository of
// its own that is removed at once. A folder from an archive is asked about without git (project_version.rs). The rest is asked of the
// project folder itself and only read. The keys and the environment of git are those of Invoke-L2Git (setup\00_wizard_steps.ps1).

use std::ffi::OsString;
use std::fs;
use std::io::{self, Read};
use std::os::windows::process::CommandExt;
use std::path::{Path, PathBuf};
use std::process::{Child, Command, Stdio};
use std::sync::mpsc::{channel, Receiver};
use std::time::{Duration, Instant};

use serde::Serialize;
use windows::Win32::System::Threading::CREATE_NO_WINDOW;

use crate::outside::Outside;
use crate::project_git::Folder;
use crate::project_version::{self, Versions};
use crate::text::is_absent;
use crate::win;

/// -RepoUrl of step 23.
pub const REPOSITORY: &str = "https://github.com/ViacheslavNechyporenko/L2SinglePlayer.git";
/// The program in a folder of Git for Windows, as setup\28_git_find.ps1 looks for it.
const GIT_IN_ITS_FOLDER: &str = r"cmd\git.exe";
/// MinGit of step 28.
const GIT_OF_THE_PROJECT: &str = r"tools\git\cmd\git.exe";
const LIMIT: Duration = Duration::from_secs(20);
const LOOK: Duration = Duration::from_millis(20);
/// The output of a process that has ended comes at once, unless somebody it started keeps the pipe.
const LAST_WORDS: Duration = Duration::from_secs(2);

#[derive(Debug, Clone, Copy, PartialEq, Eq, Serialize)]
#[serde(rename_all = "camelCase")]
pub enum AnswerKind {
    Latest,
    Newer,
    NoGit,
    /// `details` - the words of git, if there were any.
    NoAnswer,
    /// The main repository has no such branch.
    NoBranch,
    /// A folder from an archive: the numbers of the channels are in `versions`.
    Versions,
    /// This Windows has no curl.exe.
    NoCurl,
    /// GitHub answered something else: too many questions. `details` - the code of the answer.
    Refused,
    /// Nothing was asked: the folder is not on a channel, or a step works in it.
    Closed,
}

#[derive(Debug, Clone, PartialEq, Eq, Serialize)]
pub struct UpdateAnswer {
    pub kind: AnswerKind,
    pub branch: Option<String>,
    pub sha: Option<String>,
    /// The commit of the branch in the main repository.
    pub tip: Option<String>,
    /// How many new commits; None - not known before they are downloaded.
    pub count: Option<u64>,
    pub versions: Option<Versions>,
    pub details: Option<String>,
}

impl UpdateAnswer {
    pub fn closed() -> Self {
        Self::without_commit(AnswerKind::Closed)
    }

    pub fn without_commit(kind: AnswerKind) -> Self {
        Self { kind, branch: None, sha: None, tip: None, count: None, versions: None, details: None }
    }
}

/// How a run of git, or of another program without a window, has ended.
#[derive(Debug, Clone, PartialEq, Eq)]
pub enum ProgramEnd {
    /// There is no such program, or it does not start.
    Absent,
    TimedOut,
    Code { code: i32, out: String, err: String },
}

/// The last word of git, "fatal: ...", or of curl.
pub fn last_line(text: &str) -> Option<String> {
    text.lines().map(str::trim).rfind(|line| !line.is_empty()).map(str::to_string)
}

pub fn check(root: &Path, folder: &Folder, outside: &dyn Outside) -> UpdateAnswer {
    let (branch, sha) = match folder {
        Folder::Git { branch, sha, channel: true } => (branch, sha),
        Folder::Zip => return project_version::check(outside),
        Folder::Git { .. } | Folder::Own => return UpdateAnswer::closed(),
    };
    let answer = |kind| UpdateAnswer { branch: Some(branch.clone()), sha: Some(sha.clone()), ..UpdateAnswer::without_commit(kind) };
    let name = format!("refs/heads/{branch}");
    let out = match outside.git(root, false, &["ls-remote", REPOSITORY, &name]) {
        ProgramEnd::Absent => return answer(AnswerKind::NoGit),
        ProgramEnd::TimedOut => return answer(AnswerKind::NoAnswer),
        ProgramEnd::Code { code: 0, out, .. } => out,
        ProgramEnd::Code { err, .. } => return UpdateAnswer { details: last_line(&err), ..answer(AnswerKind::NoAnswer) },
    };
    let tip = out.lines().filter_map(|line| line.split_once('\t')).find(|(_, found)| found.trim() == name);
    let Some(tip) = tip.map(|(tip, _)| tip.trim().to_string()) else {
        return answer(AnswerKind::NoBranch);
    };
    let count = if tip == *sha { Some(0) } else { new_commits(root, &tip, outside) };
    let kind = if count == Some(0) { AnswerKind::Latest } else { AnswerKind::Newer };
    UpdateAnswer { tip: Some(tip), count: count.filter(|count| *count > 0), ..answer(kind) }
}

/// None - the folder does not have this commit yet. 0 - it has it and has gone further by itself.
fn new_commits(root: &Path, tip: &str, outside: &dyn Outside) -> Option<u64> {
    let ask = |args: &[&str]| match outside.git(root, true, args) {
        ProgramEnd::Code { code: 0, out, .. } => Some(out),
        _ => None,
    };
    ask(&["cat-file", "-e", &format!("{tip}^{{commit}}")])?;
    ask(&["rev-list", "--count", &format!("HEAD..{tip}")])?.trim().parse().ok()
}

/// The files a folder with a database of its own cannot do without: the start file of its server runs the second one.
const OF_LOCAL_DATABASE: [&str; 2] = ["setup/32_local_db.ps1", "setup/32_local_db_run.ps1"];
/// In .gitignore, and nobody else's.
const LOOK_REPOSITORY: &str = r"setup\tmp\launcher_look";
/// A process of git that was ended lets its files go a moment later.
const REMOVE_TRIES: usize = 10;
const REMOVE_PAUSE: Duration = Duration::from_millis(100);

/// Removed whatever has come of it.
struct LookRepository(PathBuf);

impl LookRepository {
    /// None - what a broken look has left here cannot be removed.
    fn new(root: &Path) -> Option<Self> {
        let folder = root.join(LOOK_REPOSITORY);
        remove(&folder).then_some(Self(folder))
    }
}

impl Drop for LookRepository {
    fn drop(&mut self) {
        remove(&self.0);
    }
}

fn remove(folder: &Path) -> bool {
    for attempt in 0..REMOVE_TRIES {
        if attempt > 0 {
            std::thread::sleep(REMOVE_PAUSE);
        }
        make_writable(folder);
        match fs::remove_dir_all(folder) {
            Err(error) if !is_absent(&error) => {}
            _ => return true,
        }
    }
    false
}

/// Git makes the files of its objects read-only, and not every disk lets one delete such a file.
fn make_writable(folder: &Path) {
    // A link is no folder here: it may lead anywhere.
    let is_folder = fs::symlink_metadata(folder).is_ok_and(|meta| meta.is_dir());
    for entry in is_folder.then(|| fs::read_dir(folder).ok()).flatten().into_iter().flatten().flatten() {
        let Ok(meta) = entry.metadata() else {
            continue;
        };
        if meta.is_dir() {
            make_writable(&entry.path());
        } else if meta.is_file() && meta.permissions().readonly() {
            let mut permissions = meta.permissions();
            // On Windows this is the mark "read-only" and nothing more.
            #[allow(clippy::permissions_set_readonly_false)]
            permissions.set_readonly(false);
            let _ = fs::set_permissions(entry.path(), permissions);
        }
    }
}

/// Whether the version of this branch in the main repository knows a database in the game folder. None - it is not known: no Git, no
/// answer, no such branch.
pub fn knows_local_database(root: &Path, branch: &str, outside: &dyn Outside) -> Option<bool> {
    let repository = LookRepository::new(root)?;
    let folder = repository.0.to_string_lossy();
    let ask = |args: &[&str]| match outside.git(root, false, args) {
        ProgramEnd::Code { code: 0, out, .. } => Some(out),
        _ => None,
    };
    let name = format!("refs/heads/{branch}");
    ask(&["init", "-q", "--bare", &folder])?;
    ask(&["--git-dir", &folder, "fetch", "-q", "--depth=1", "--no-tags", "--filter=blob:none", REPOSITORY, &name])?;
    // By the names: "cat-file" would download the files themselves.
    let [step, run] = OF_LOCAL_DATABASE;
    let found = ask(&["--git-dir", &folder, "ls-tree", "--name-only", "FETCH_HEAD", step, run])?;
    Some(OF_LOCAL_DATABASE.iter().all(|file| found.lines().any(|line| line.trim() == *file)))
}

/// Where git may be: PATH, the project, the folders its installer offers.
pub fn candidates(root: &Path, variable: &dyn Fn(&str) -> Option<OsString>) -> Vec<PathBuf> {
    let path = variable("PATH").unwrap_or_default();
    // An entry that is not absolute would be looked for in whatever folder the launcher was started from.
    let of_path = std::env::split_paths(&path).filter(|folder| folder.is_absolute()).map(|folder| folder.join("git.exe"));
    let programs = variable("ProgramW6432").or_else(|| variable("ProgramFiles"));
    let known = [variable("LOCALAPPDATA").map(|folder| PathBuf::from(folder).join(r"Programs\Git")), programs.map(|folder| PathBuf::from(folder).join("Git"))];
    let known = known.into_iter().flatten().map(|folder| folder.join(GIT_IN_ITS_FOLDER));
    of_path.chain([root.join(GIT_OF_THE_PROJECT)]).chain(known).filter(|file| file.is_file()).collect()
}

/// `inside` - in the project folder; else git has nothing to do with it.
pub fn git(root: &Path, inside: bool, args: &[&str]) -> ProgramEnd {
    // One that does not start is no Git: the next one may.
    candidates(root, &|name| std::env::var_os(name))
        .iter()
        .find_map(|exe| run(command(exe, inside.then_some(root), args), LIMIT).ok())
        .unwrap_or(ProgramEnd::Absent)
}

fn command(exe: &Path, folder: Option<&Path>, args: &[&str]) -> Command {
    let mut command = Command::new(exe);
    for key in ["core.quotepath=off", "credential.helper=", "http.lowSpeedLimit=1000", "http.lowSpeedTime=60"] {
        command.args(["-c", key]);
    }
    if let Some(folder) = folder {
        command.arg("-C").arg(folder);
        // A folder without a .git of its own must not find the one of a folder above it.
        if let Some(above) = folder.parent() {
            command.env("GIT_CEILING_DIRECTORIES", above.to_string_lossy().replace('\\', "/"));
        }
    }
    command.args(args).env("GIT_TERMINAL_PROMPT", "0").env("GCM_INTERACTIVE", "never");
    command.current_dir(folder.map_or_else(std::env::temp_dir, Path::to_path_buf));
    command
}

/// Away from this thread: a full pipe would stop the process.
fn words(mut pipe: impl Read + Send + 'static) -> Receiver<String> {
    let (sender, receiver) = channel();
    std::thread::spawn(move || {
        let mut bytes = Vec::new();
        let _ = pipe.read_to_end(&mut bytes);
        let _ = sender.send(String::from_utf8_lossy(&bytes).into_owned());
    });
    receiver
}

/// With all it has started: git asks the network through a process of its own.
fn end_tree(child: &mut Child) {
    let pid = child.id().to_string();
    let taskkill = win::system_folder().map(|folder| folder.join("taskkill.exe"));
    let _ = taskkill.and_then(|exe| Command::new(exe).args(["/T", "/F", "/PID", &pid]).creation_flags(CREATE_NO_WINDOW.0).output());
    let _ = child.kill();
    let _ = child.wait();
}

/// Err - it did not start.
pub fn run(mut command: Command, limit: Duration) -> io::Result<ProgramEnd> {
    command.stdin(Stdio::null()).stdout(Stdio::piped()).stderr(Stdio::piped()).creation_flags(CREATE_NO_WINDOW.0);
    let mut child = command.spawn()?;
    let (out, err) = (child.stdout.take().map(words), child.stderr.take().map(words));
    let started = Instant::now();
    let status = loop {
        if let Some(status) = child.try_wait()? {
            break status;
        }
        if started.elapsed() >= limit {
            end_tree(&mut child);
            return Ok(ProgramEnd::TimedOut);
        }
        std::thread::sleep(LOOK);
    };
    let text = |words: Option<Receiver<String>>| words.and_then(|words| words.recv_timeout(LAST_WORDS).ok()).unwrap_or_default();
    Ok(ProgramEnd::Code { code: status.code().unwrap_or(-1), out: text(out), err: text(err) })
}

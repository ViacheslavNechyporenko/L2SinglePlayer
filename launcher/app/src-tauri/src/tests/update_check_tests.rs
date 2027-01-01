// The question about a new version. Git is a stand-in here, and nothing is asked of the network; where a process is needed it is one of
// Windows itself.

use std::collections::HashMap;
use std::ffi::OsString;
use std::fs;
use std::path::{Path, PathBuf};
use std::process::Command;
use std::sync::atomic::{AtomicBool, AtomicUsize, Ordering};
use std::sync::{Arc, Barrier};
use std::time::{Duration, Instant};

use serde_json::json;

use super::project_git_tests::on_branch;
use super::start_tests::{inspector, project, FakeWindows, Scene};
use super::step_lock_tests::{hold, UPDATE};
use super::TempDir;
use crate::project_git::Folder;
use crate::update_check::{candidates, check, knows_local_database, run, AnswerKind, ProgramEnd, UpdateAnswer, REPOSITORY};
use crate::win;

const SHA: &str = "1111111111111111111111111111111111111111";
const TIP: &str = "2222222222222222222222222222222222222222";

pub fn said(code: i32, out: &str, err: &str) -> ProgramEnd {
    ProgramEnd::Code { code, out: out.into(), err: err.into() }
}

fn ask(folder: &Folder, git: impl Fn(bool, &[&str]) -> ProgramEnd + Send + Sync + 'static) -> UpdateAnswer {
    let temp = TempDir::new();
    let windows = FakeWindows::new(Scene::Nothing);
    windows.git_says(git);
    check(temp.path(), folder, &windows)
}

fn dev() -> Folder {
    Folder::Git { branch: "dev".into(), sha: SHA.into(), channel: true }
}

/// (the kind, the tip, the count)
fn brief(answer: UpdateAnswer) -> (AnswerKind, Option<String>, Option<u64>) {
    assert_eq!((answer.branch.as_deref(), answer.sha.as_deref()), (Some("dev"), Some(SHA)));
    (answer.kind, answer.tip, answer.count)
}

/// `inside` - what the folder answers to cat-file and to rev-list.
fn with_tip(tip: &'static str, has: i32, count: &'static str) -> UpdateAnswer {
    ask(&dev(), move |inside, args| match args {
        ["ls-remote", url, name] => {
            assert_eq!((inside, *url, *name), (false, REPOSITORY, "refs/heads/dev"));
            said(0, &format!("{tip}\trefs/heads/dev\n"), "")
        }
        ["cat-file", "-e", commit] if inside => {
            assert_eq!(*commit, format!("{tip}^{{commit}}"));
            said(has, "", "")
        }
        ["rev-list", "--count", range] if inside => {
            assert_eq!(*range, format!("HEAD..{tip}"));
            said(0, count, "")
        }
        other => panic!("{other:?}"),
    })
}

#[test]
fn a_new_version() {
    let tip = Some(TIP.to_string());
    assert_eq!(brief(with_tip(SHA, 1, "")), (AnswerKind::Latest, Some(SHA.to_string()), None));
    // Not downloaded yet: how many is not known.
    assert_eq!(brief(with_tip(TIP, 128, "")), (AnswerKind::Newer, tip.clone(), None));
    assert_eq!(brief(with_tip(TIP, 0, "7\n")), (AnswerKind::Newer, tip.clone(), Some(7)));
    // The folder has gone further by itself.
    assert_eq!(brief(with_tip(TIP, 0, "0\n")), (AnswerKind::Latest, tip, None));
}

#[test]
fn no_answer() {
    assert_eq!(brief(ask(&dev(), |_, _| ProgramEnd::Absent)), (AnswerKind::NoGit, None, None));
    assert_eq!(brief(ask(&dev(), |_, _| ProgramEnd::TimedOut)), (AnswerKind::NoAnswer, None, None));
    let words = "warning: x\nfatal: unable to access 'https://github.com/': Could not resolve host: github.com\n\n";
    let answer = ask(&dev(), move |_, _| said(128, "", words));
    assert_eq!(answer.details.as_deref(), words.lines().nth(1));
    assert_eq!(brief(answer), (AnswerKind::NoAnswer, None, None));
    assert_eq!(brief(ask(&dev(), |_, _| said(0, "", ""))), (AnswerKind::NoBranch, None, None));
    // A folder without a channel asks nobody: the stand-ins would fail the test.
    for folder in [Folder::Own, Folder::Git { branch: "feature/x".into(), sha: SHA.into(), channel: false }] {
        assert_eq!(ask(&folder, |_, _| panic!()), UpdateAnswer::closed());
    }
}

pub const LOOK_FOLDER: &str = r"setup\tmp\launcher_look";

/// Git that makes the repository of the look, as the real one does: with a read-only file inside. It must be asked exactly so, in this
/// order, about this branch and never about the project folder. `files` - how the last command ends.
pub fn git_of(branch: &'static str, files: ProgramEnd) -> impl Fn(bool, &[&str]) -> ProgramEnd + Send + Sync + 'static {
    git_that_fails(branch, files, None)
}

/// `at` - this command ends otherwise.
fn git_that_fails(
    branch: &'static str,
    files: ProgramEnd,
    at: Option<(&'static str, ProgramEnd)>,
) -> impl Fn(bool, &[&str]) -> ProgramEnd + Send + Sync + 'static {
    move |inside, args| {
        assert!(!inside, "{args:?}");
        let (verb, folder, good) = match args {
            ["init", "-q", "--bare", folder] => {
                let pack = Path::new(folder).join(r"objects\pack");
                assert!(!pack.exists(), "what was left of the last time is removed first");
                fs::create_dir_all(&pack).unwrap();
                let file = pack.join("a.pack");
                fs::write(&file, "x").unwrap();
                let mut permissions = fs::metadata(&file).unwrap().permissions();
                permissions.set_readonly(true);
                fs::set_permissions(&file, permissions).unwrap();
                ("init", folder, said(0, "", ""))
            }
            ["--git-dir", folder, "fetch", "-q", "--depth=1", "--no-tags", "--filter=blob:none", url, name] => {
                assert_eq!((*url, *name), (REPOSITORY, &*format!("refs/heads/{branch}")));
                ("fetch", folder, said(0, "", "From github.com\n"))
            }
            ["--git-dir", folder, "ls-tree", "--name-only", "FETCH_HEAD", "setup/32_local_db.ps1", "setup/32_local_db_run.ps1"] => {
                ("ls-tree", folder, files.clone())
            }
            other => panic!("{other:?}"),
        };
        assert!(folder.ends_with(LOOK_FOLDER) && Path::new(folder).join(r"objects\pack\a.pack").is_file());
        match &at {
            Some((broken, end)) if *broken == verb => end.clone(),
            _ => good,
        }
    }
}

/// Whether the new version knows a database in the game folder. Nothing is left of the look, whatever has come of it.
#[test]
fn the_local_database_of_a_new_version() {
    let both = "setup/32_local_db.ps1\nsetup/32_local_db_run.ps1\n";
    type Git = Box<dyn Fn(bool, &[&str]) -> ProgramEnd + Send + Sync>;
    let ask = |git: Git| {
        let temp = TempDir::new();
        // A look that was broken off left its repository, with a read-only file too.
        let left = temp.file(&format!(r"{LOOK_FOLDER}\objects\pack\old.pack"), "");
        let mut permissions = fs::metadata(&left).unwrap().permissions();
        permissions.set_readonly(true);
        fs::set_permissions(&left, permissions).unwrap();
        // It is no business of ours what else lies there.
        temp.file(r"setup\tmp\another\file.txt", "");
        let windows = FakeWindows::new(Scene::Nothing);
        windows.git_says(move |inside, args| git(inside, args));
        let answer = knows_local_database(temp.path(), "dev", &windows);
        assert!(!temp.path().join(LOOK_FOLDER).exists());
        assert!(temp.path().join(r"setup\tmp\another\file.txt").is_file());
        answer
    };
    for (out, answer) in [
        (both, true),
        ("setup/32_local_db.ps1\r\nsetup/32_local_db_run.ps1\r\n", true),
        ("setup/32_local_db.ps1\n", false),
        ("setup/32_local_db_run.ps1\n", false),
        ("", false),
    ] {
        assert_eq!(ask(Box::new(git_of("dev", said(0, out, "")))), Some(answer), "{out:?}");
    }
    for verb in ["init", "fetch", "ls-tree"] {
        for end in [ProgramEnd::Absent, ProgramEnd::TimedOut, said(128, both, "fatal: couldn't find remote ref refs/heads/dev")] {
            assert_eq!(ask(Box::new(git_that_fails("dev", said(0, both, ""), Some((verb, end.clone()))))), None, "{verb}: {end:?}");
        }
    }
    // Nothing of it was made: there is no Git.
    assert_eq!(ask(Box::new(|_, _| ProgramEnd::Absent)), None);
}

#[test]
fn shape() {
    let json = |answer| serde_json::to_value(answer).unwrap();
    let expected = json!({"kind": "newer", "branch": "dev", "sha": SHA, "tip": TIP, "count": 7, "versions": null, "details": null});
    assert_eq!(json(with_tip(TIP, 0, "7")), expected);
    let nothing = json!({"kind": "closed", "branch": null, "sha": null, "tip": null, "count": null, "versions": null, "details": null});
    assert_eq!(json(UpdateAnswer::closed()), nothing);
    let kinds = [AnswerKind::Latest, AnswerKind::NoGit, AnswerKind::NoAnswer, AnswerKind::NoBranch, AnswerKind::Versions, AnswerKind::NoCurl, AnswerKind::Refused];
    let words = json!(["latest", "noGit", "noAnswer", "noBranch", "versions", "noCurl", "refused"]);
    assert_eq!(serde_json::to_value(kinds).unwrap(), words);
}

/// Two questions at once are one question; the next one is asked anew. A step in the folder closes it.
#[test]
fn one_question_at_a_time() {
    let temp = project();
    on_branch(&temp, "dev", SHA);
    let windows = FakeWindows::new(Scene::Works);
    let (asked, answers) = (Arc::new(AtomicUsize::new(0)), Arc::new(AtomicBool::new(false)));
    let (counts, gate) = (asked.clone(), answers.clone());
    windows.git_says(move |_, _| {
        counts.fetch_add(1, Ordering::SeqCst);
        while !gate.load(Ordering::SeqCst) {
            std::thread::sleep(Duration::from_millis(5));
        }
        said(0, &format!("{SHA}\trefs/heads/dev\n"), "")
    });
    let inspector = inspector(&temp, &windows);
    let together = Arc::new(Barrier::new(4));
    let questions: Vec<_> = (0..3)
        .map(|_| {
            let (inspector, together) = (inspector.clone(), together.clone());
            std::thread::spawn(move || {
                together.wait();
                inspector.check_update()
            })
        })
        .collect();
    together.wait();
    std::thread::sleep(Duration::from_millis(200));
    // The checks do not wait for it: a check that did would never end here.
    assert_eq!(inspector.inspect().setup.unwrap().folder, dev());
    answers.store(true, Ordering::SeqCst);
    for question in questions {
        assert_eq!(question.join().unwrap().kind, AnswerKind::Latest);
    }
    assert_eq!(asked.load(Ordering::SeqCst), 1);
    inspector.check_update();
    assert_eq!(asked.load(Ordering::SeqCst), 2);
    let _step = hold(&temp.file(UPDATE, ""));
    assert_eq!(inspector.check_update(), UpdateAnswer::closed());
}

/// The order of setup\28_git_find.ps1 as far as it can be known without the registry.
#[test]
fn where_git_is_looked_for() {
    let temp = TempDir::new();
    let (root, root_file) = (temp.path().join("project"), |file: &str| temp.file(file, ""));
    let path = root_file(r"in path\git.exe");
    let own = root_file(r"project\tools\git\cmd\git.exe");
    let user = root_file(r"local\Programs\Git\cmd\git.exe");
    let system = root_file(r"programs\Git\cmd\git.exe");
    let folder = |name: &str| temp.path().join(name).into_os_string();
    let mut variables: HashMap<&str, OsString> = HashMap::from([
        ("PATH", std::env::join_paths([PathBuf::from("tools"), folder("nothing").into(), folder("in path").into()]).unwrap()),
        ("LOCALAPPDATA", folder("local")),
        ("ProgramW6432", folder("programs")),
        ("ProgramFiles", folder("programs (x86)")),
    ]);
    assert_eq!(candidates(&root, &|name| variables.get(name).cloned()), [path, own.clone(), user, system.clone()]);
    variables.retain(|name, _| *name == "ProgramFiles");
    root_file(r"programs (x86)\Git\cmd\git.exe");
    assert_eq!(candidates(&root, &|name| variables.get(name).cloned()).len(), 2);
    std::fs::remove_dir_all(&root).unwrap();
    assert!(candidates(&root, &|_| None).is_empty());
}

#[test]
fn a_process_that_answers_or_not() {
    let system = win::system_folder().unwrap();
    let cmd = |line: &str| {
        let mut command = Command::new(system.join("cmd.exe"));
        command.args(["/d", "/c", line]);
        command
    };
    let enough = Duration::from_secs(20);
    assert_eq!(run(cmd("echo one& echo two>&2& exit 3"), enough).unwrap(), said(3, "one\r\n", "two\r\n"));
    // More than a pipe holds.
    let ProgramEnd::Code { code: 0, out, .. } = run(cmd("for /l %i in (1,1,20000) do @echo 0123456789"), enough).unwrap() else { panic!() };
    assert_eq!(out.lines().count(), 20_000);
    // It hangs in a child of its own: both are ended.
    let started = Instant::now();
    assert_eq!(run(cmd("ping -n 60 127.0.0.1"), Duration::from_millis(500)).unwrap(), ProgramEnd::TimedOut);
    assert!(started.elapsed() < Duration::from_secs(20));
    assert!(run(Command::new(system.join("no such program.exe")), enough).is_err());
}

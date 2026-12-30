// One question to the public pages of the main repository on GitHub, without a key, by the curl.exe of Windows. Who asks:
// launcher_release.rs, project_version.rs and launcher_contract.rs. Nothing of this computer goes with it.

use std::process::Command;
use std::time::Duration;

use crate::outside::Outside;
use crate::update_check::{last_line, run, ProgramEnd};
use crate::win;

/// curl ends by itself after 20 seconds; this is for one that does not.
const LIMIT: Duration = Duration::from_secs(25);

/// What curl is started with. "-q" is good only as the first one: the .curlrc of the player is not for us. There is no "-L": whoever sends us
/// elsewhere is not followed. The code of the answer goes on a line of its own after it.
pub fn args<'a>(accept: &'a str, url: &'a str) -> [&'a str; 15] {
    [
        "-q",
        "-sS",
        "--proto",
        "=https",
        "--connect-timeout",
        "10",
        "--max-time",
        "20",
        "--user-agent",
        "L2SinglePlayer-launcher",
        "--header",
        accept,
        "--write-out",
        "\\n%{http_code}",
        url,
    ]
}

pub enum Reply {
    /// This Windows has no curl.exe.
    NoCurl,
    /// With the words of curl, if there were any.
    Silence(Option<String>),
    /// The code of the answer; None - there was none in its place.
    Answer { code: Option<u16>, body: String },
}

pub fn ask(outside: &dyn Outside, accept: &str, url: &str) -> Reply {
    match outside.curl(&args(accept, url)) {
        ProgramEnd::Absent => Reply::NoCurl,
        ProgramEnd::TimedOut => Reply::Silence(None),
        ProgramEnd::Code { code: 0, out, .. } => {
            let (body, code) = out.rsplit_once('\n').unwrap_or_default();
            Reply::Answer { code: code.trim().parse().ok(), body: body.to_string() }
        }
        ProgramEnd::Code { err, .. } => Reply::Silence(last_line(&err)),
    }
}

/// How such an answer is told of.
pub fn code_word(code: Option<u16>) -> Option<String> {
    code.map(|code| format!("HTTP {code}"))
}

/// Only the one of Windows: a curl.exe in PATH may be anybody's.
pub fn curl(args: &[&str]) -> ProgramEnd {
    let end = win::system_folder().and_then(|folder| {
        let mut command = Command::new(folder.join("curl.exe"));
        command.args(args).current_dir(folder);
        run(command, LIMIT)
    });
    end.unwrap_or(ProgramEnd::Absent)
}

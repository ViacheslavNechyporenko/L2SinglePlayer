// Launcher prototype fixture (plan section 5.2, experiments E1, E2, E6).
//
// Every process prints exactly N lines to stdout and N lines to stderr, each with Cyrillic text,
// so the launcher can count lines and check the encoding. Nothing else is printed unless an
// argument is wrong or the child cannot be started.
//
//   fixture-echo [--lines N] [--child] [--hang]
//
//   --lines N   lines per stream (default 5, 0 allowed)
//   --child     start a copy of this program as a child process (same --lines and --hang)
//   --hang      after printing, sleep until killed
//   --child-of  internal: set by the parent for its child

use std::io::{self, Write};
use std::process::{Child, Command, ExitCode};
use std::thread;
use std::time::Duration;

const DEFAULT_LINES: u32 = 5;
const USAGE: &str = "usage: fixture-echo [--lines N] [--child] [--hang]";

#[derive(Debug, PartialEq, Eq)]
struct Options {
    lines: u32,
    child: bool,
    hang: bool,
    parent_pid: Option<u32>,
}

fn parse_args<I: IntoIterator<Item = String>>(args: I) -> Result<Options, String> {
    let mut options = Options {
        lines: DEFAULT_LINES,
        child: false,
        hang: false,
        parent_pid: None,
    };
    let mut args = args.into_iter();
    while let Some(arg) = args.next() {
        match arg.as_str() {
            "--lines" => {
                let value = args.next().ok_or("--lines needs a number")?;
                options.lines = value
                    .parse()
                    .map_err(|_| format!("--lines: not a number: {value}"))?;
            }
            "--child" => options.child = true,
            "--hang" => options.hang = true,
            "--child-of" => {
                let value = args.next().ok_or("--child-of needs a pid")?;
                let pid = value
                    .parse()
                    .map_err(|_| format!("--child-of: not a pid: {value}"))?;
                options.parent_pid = Some(pid);
            }
            other => return Err(format!("unknown argument: {other}")),
        }
    }
    if options.child && options.parent_pid.is_some() {
        return Err("--child and --child-of together: a child does not start another child".into());
    }
    Ok(options)
}

fn role(options: &Options) -> String {
    match options.parent_pid {
        Some(pid) => format!("child of {pid}"),
        None => "main".to_string(),
    }
}

fn stdout_line(pid: u32, role: &str, index: u32, total: u32) -> String {
    format!("[echo pid={pid} {role}] stdout {index}/{total}: проверка кириллицы — ёЁ, Привет")
}

fn stderr_line(pid: u32, role: &str, index: u32, total: u32) -> String {
    format!("[echo pid={pid} {role}] stderr {index}/{total}: ошибка для проверки — ёЁ, Пока")
}

/// Prints the lines, flushing each one so a reader sees it at once.
fn print_lines(options: &Options) -> io::Result<()> {
    let pid = std::process::id();
    let role = role(options);
    let stdout = io::stdout();
    let stderr = io::stderr();
    let mut out = stdout.lock();
    let mut err = stderr.lock();
    for index in 1..=options.lines {
        writeln!(out, "{}", stdout_line(pid, &role, index, options.lines))?;
        out.flush()?;
        writeln!(err, "{}", stderr_line(pid, &role, index, options.lines))?;
        err.flush()?;
    }
    Ok(())
}

/// Starts a copy of this program; it inherits stdout and stderr.
fn start_child(options: &Options) -> io::Result<Child> {
    let exe = std::env::current_exe()?;
    let mut command = Command::new(exe);
    command
        .arg("--lines")
        .arg(options.lines.to_string())
        .arg("--child-of")
        .arg(std::process::id().to_string());
    if options.hang {
        command.arg("--hang");
    }
    command.spawn()
}

fn hang_forever() -> ! {
    loop {
        thread::sleep(Duration::from_secs(3600));
    }
}

fn main() -> ExitCode {
    let options = match parse_args(std::env::args().skip(1)) {
        Ok(options) => options,
        Err(message) => {
            eprintln!("fixture-echo: {message}");
            eprintln!("{USAGE}");
            return ExitCode::from(2);
        }
    };

    if let Err(e) = print_lines(&options) {
        eprintln!("fixture-echo: write failed: {e}");
        return ExitCode::from(3);
    }

    let child = if options.child {
        match start_child(&options) {
            Ok(child) => Some(child),
            Err(e) => {
                eprintln!("fixture-echo: cannot start the child: {e}");
                return ExitCode::from(4);
            }
        }
    } else {
        None
    };

    if options.hang {
        hang_forever();
    }

    if let Some(mut child) = child {
        match child.wait() {
            Ok(status) if status.success() => {}
            Ok(status) => {
                eprintln!("fixture-echo: child failed: {status}");
                return ExitCode::from(5);
            }
            Err(e) => {
                eprintln!("fixture-echo: waiting for the child failed: {e}");
                return ExitCode::from(5);
            }
        }
    }
    ExitCode::SUCCESS
}

#[cfg(test)]
mod tests {
    use super::*;

    fn args(list: &[&str]) -> Vec<String> {
        list.iter().map(|s| s.to_string()).collect()
    }

    #[test]
    fn defaults() {
        let options = parse_args(args(&[])).unwrap();
        assert_eq!(
            options,
            Options {
                lines: DEFAULT_LINES,
                child: false,
                hang: false,
                parent_pid: None
            }
        );
    }

    #[test]
    fn all_keys() {
        let options = parse_args(args(&["--lines", "0", "--child", "--hang"])).unwrap();
        assert_eq!(options.lines, 0);
        assert!(options.child);
        assert!(options.hang);
        let child = parse_args(args(&["--child-of", "42", "--lines", "3"])).unwrap();
        assert_eq!(child.parent_pid, Some(42));
        assert_eq!(role(&child), "child of 42");
    }

    #[test]
    fn bad_arguments_are_rejected() {
        assert!(parse_args(args(&["--lines"])).is_err());
        assert!(parse_args(args(&["--lines", "-1"])).is_err());
        assert!(parse_args(args(&["--lines", "x"])).is_err());
        assert!(parse_args(args(&["--what"])).is_err());
        assert!(parse_args(args(&["--child", "--child-of", "1"])).is_err());
    }

    #[test]
    fn lines_carry_index_and_cyrillic() {
        let out = stdout_line(7, "main", 2, 3);
        assert!(out.contains("stdout 2/3"));
        assert!(out.contains("Привет"));
        let err = stderr_line(7, "main", 3, 3);
        assert!(err.contains("stderr 3/3"));
        assert!(err.contains("Пока"));
        assert!(!out.contains('\n') && !err.contains('\n'));
    }
}

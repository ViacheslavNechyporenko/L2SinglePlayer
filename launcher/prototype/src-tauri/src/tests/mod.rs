// Unit and live tests of the prototype core (plan 5.2 `tests\`). Live tests start the fixtures (fixture-echo,
// FakeServer.java with the project JDK, step.ps1) inside run\test\<name>; they report "skipped" when a fixture
// is missing. E1 / E2 are #[ignore] and run one at a time, by exact name (see exp_tests.rs).

mod events_tests;
mod exp_tests;
mod job_tests;
mod registry_tests;
mod stop_tests;

use std::path::PathBuf;
use std::sync::Arc;
use std::time::{Duration, Instant};

use crate::launcher_core::{Core, Paths};

pub fn proto_dir() -> PathBuf {
    PathBuf::from(env!("CARGO_MANIFEST_DIR"))
        .parent()
        .expect("src-tauri has a parent")
        .to_path_buf()
}

/// A core with its own run folder (registry, logs, markers), cleaned first.
pub fn test_core(name: &str) -> Arc<Core> {
    let run = proto_dir().join("run").join("test").join(name);
    let _ = std::fs::remove_dir_all(&run);
    let paths = Paths::with_run(proto_dir(), run).expect("paths");
    Core::new(paths).expect("core")
}

pub fn have_echo(core: &Core) -> bool {
    let ok = core.paths.echo.is_file();
    if !ok {
        println!("skipped: {} is not built", core.paths.echo.display());
    }
    ok
}

pub fn have_java(core: &Core) -> bool {
    let ok = core.paths.java.is_some();
    if !ok {
        println!("skipped: no tools\\jdk-27* above {}", core.paths.proto.display());
    }
    ok
}

/// Polls `f` every 50 ms up to `limit`.
pub fn wait_until(limit: Duration, mut f: impl FnMut() -> bool) -> bool {
    let start = Instant::now();
    while start.elapsed() < limit {
        if f() {
            return true;
        }
        std::thread::sleep(Duration::from_millis(50));
    }
    f()
}

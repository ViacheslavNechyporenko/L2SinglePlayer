// Tests on temporary folders. The names of most of them have a space and Cyrillic letters.

mod admin_rights_tests;
mod after_world_tests;
mod author_pages_tests;
mod author_settings_tests;
mod channel_switch_tests;
mod client_job_tests;
mod client_tests;
mod fit_tests;
mod folder_processes_tests;
mod guard_tests;
mod health_tests;
mod hidden_start_tests;
mod hidden_step_tests;
mod job_lock_tests;
mod launcher_contract_tests;
mod launcher_release_tests;
mod links_tests;
mod llm_job_tests;
mod llm_slots_tests;
mod llm_switch_tests;
mod local_db_tests;
mod local_http_tests;
mod memory_tests;
mod module_api_tests;
mod one_look_tests;
mod pages_tests;
mod population_job_tests;
mod population_tests;
mod project_git_tests;
mod project_version_tests;
mod project_tests;
mod record_tests;
mod repair_tests;
mod report_tests;
mod root_tests;
mod running_tests;
mod server_memory_tests;
mod server_rates_tests;
mod server_windows_tests;
mod setup_guard_tests;
mod setup_job_tests;
mod setup_plan_tests;
mod setup_progress_tests;
mod setup_record_tests;
mod sleep_tests;
mod sleeper_tests;
mod start_tests;
mod strangers_tests;
mod takeover_tests;
mod step_lock_tests;
mod step_tree_tests;
mod stop_tests;
mod state_tests;
mod text_tests;
mod tray_tests;
mod update_check_tests;
mod verdict_tests;
mod video_card_tests;
mod voice_helper_tests;
mod voice_job_tests;
mod wake_tests;
mod world_part_tests;

use std::fs;
use std::path::{Path, PathBuf};
use std::sync::atomic::{AtomicUsize, Ordering};

static NEXT: AtomicUsize = AtomicUsize::new(0);

/// A folder in TEMP removed on drop.
pub struct TempDir(PathBuf);

impl TempDir {
    pub fn new() -> Self {
        Self::named("l2sp тест ")
    }

    /// The server can be built in this one: step 01 refuses a path like that of the others.
    pub fn plain() -> Self {
        Self::named("l2sp_test_")
    }

    pub fn named(start: &str) -> Self {
        let number = NEXT.fetch_add(1, Ordering::Relaxed);
        let path = std::env::temp_dir().join(format!("{start}{}_{number}", std::process::id()));
        fs::create_dir_all(&path).unwrap();
        Self(path)
    }

    pub fn path(&self) -> &Path {
        &self.0
    }

    pub fn folder(&self, relative: &str) -> PathBuf {
        let path = self.0.join(relative);
        fs::create_dir_all(&path).unwrap();
        path
    }

    pub fn file(&self, relative: &str, content: impl AsRef<[u8]>) -> PathBuf {
        let path = self.0.join(relative);
        fs::create_dir_all(path.parent().unwrap()).unwrap();
        fs::write(&path, content).unwrap();
        path
    }
}

impl Drop for TempDir {
    fn drop(&mut self) {
        let _ = fs::remove_dir_all(&self.0);
    }
}

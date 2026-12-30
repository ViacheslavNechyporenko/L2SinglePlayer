// The voice of the bots (step 25, ADR-0037 of the project): which of its files are in the folder, what their download takes, and what the
// page is told of it. Only looks and rules: setup_job.rs runs the step, voice_helper.rs turns the helper on.

use std::collections::HashMap;
use std::fs;
use std::path::Path;

use serde::Serialize;

use crate::hidden_step::StepFailure;
use crate::setup_phases::{
    disk_bytes, usual_seconds, PhaseId, StageId, SPARE_BYTES, VOICE_ENGINE_BYTES, VOICE_ENGINE_FOLDER, VOICE_SPEECH_BYTES,
    VOICE_VOICES_BYTES, VOICE_VOICES_FOLDER,
};
use crate::setup_plan::STEP_VOICE;
use crate::text::{read_text, FileText};

/// All that step 25 puts in place, and what start_voice.bat and the helper look for.
pub const FILES: [&str; 7] = [
    r"voice\whisper\Release\whisper-server.exe",
    r"voice\whisper\ggml-small.bin",
    PIPER,
    r"voice\voices\ru_RU-irina-medium.onnx",
    r"voice\voices\ru_RU-irina-medium.onnx.json",
    r"voice\voices\ru_RU-ruslan-medium.onnx",
    r"voice\voices\ru_RU-ruslan-medium.onnx.json",
];
const PIPER: &str = r"voice\piper\piper.exe";
const FOLDER: &str = "voice";
/// The step deletes each of these last, when what was in it is in its place.
const ENGINE_ARCHIVE: &str = r"voice\whisper-bin-x64.zip";
const SPEECH_ARCHIVE: &str = r"voice\piper_windows_amd64.zip";
/// A step 25 without this word is older than the launcher: two of them at once would write into the same files, and nobody would see it.
pub const STEP_WORD: &str = "25_voice.lock";
/// One part for every address the step tries.
const PARTS: [&str; 3] = [".part1", ".part2", ".part"];
/// The guide of the companions: the one to print, or the page it is made of.
const GUIDES: [&str; 2] = [r"docs\companion_guide.pdf", r"docs\companion_guide.html"];
pub const START: &str = "start_voice.bat";

pub fn count(root: &Path) -> usize {
    FILES.iter().filter(|file| root.join(file).is_file()).count()
}

/// The name of the file a part is of; None - it is no part.
fn whole_name(name: &str) -> Option<&str> {
    let split = PARTS.iter().filter_map(|part| name.len().checked_sub(part.len()).filter(|at| name.is_char_boundary(*at)).zip(Some(part)));
    split.into_iter().find(|(at, part)| name[*at..].eq_ignore_ascii_case(part)).map(|(at, _)| &name[..at])
}

/// A download that stopped: the step goes on from its part.
pub fn has_part(folder: &Path) -> bool {
    let Ok(entries) = fs::read_dir(folder) else {
        return false;
    };
    entries.flatten().any(|entry| match entry.file_type() {
        Ok(kind) if kind.is_dir() => has_part(&entry.path()),
        Ok(_) => whole_name(&entry.file_name().to_string_lossy()).is_some(),
        Err(_) => false,
    })
}

/// All that a folder holds of the downloads, the unfinished ones too. Two parts of one file are the same bytes from two addresses.
pub fn downloaded(folder: &Path) -> Option<u64> {
    let mut sizes: HashMap<String, u64> = HashMap::new();
    let mut inner = 0;
    for entry in fs::read_dir(folder).ok()?.flatten() {
        // Asked of the file itself: the size in the list of a folder is behind while the file is being written.
        let Ok(meta) = fs::metadata(entry.path()) else {
            continue;
        };
        if meta.is_dir() {
            inner += downloaded(&entry.path()).unwrap_or(0);
            continue;
        }
        let name = entry.file_name().to_string_lossy().into_owned();
        let size = sizes.entry(whole_name(&name).unwrap_or(&name).to_ascii_lowercase()).or_default();
        *size = meta.len().max(*size);
    }
    Some(inner + sizes.values().sum::<u64>())
}

/// The voice as the page offers to download it. The sizes are those of the wizard: the step tells none.
#[derive(Debug, Clone, PartialEq, Eq, Serialize)]
pub struct VoiceOffer {
    pub bytes: u64,
    /// What it takes when it is in its place.
    pub disk: u64,
    /// What has to be free before it. What is downloaded already is not counted.
    pub needed: u64,
    pub seconds: u64,
}

/// None - all of it is here, or this version of the project has no step 25 with a lock.
pub fn offer(root: &Path) -> Option<VoiceOffer> {
    if count(root) == FILES.len() || !has_step(root) {
        return None;
    }
    let here = |folder: &str, whole: u64| downloaded(&root.join(folder)).unwrap_or(0).min(whole);
    let speech = if root.join(PIPER).is_file() { VOICE_SPEECH_BYTES } else { 0 };
    let here = here(VOICE_ENGINE_FOLDER, VOICE_ENGINE_BYTES) + speech + here(VOICE_VOICES_FOLDER, VOICE_VOICES_BYTES);
    let disk = disk_bytes(StageId::Voice);
    Some(VoiceOffer {
        bytes: VOICE_ENGINE_BYTES + VOICE_SPEECH_BYTES + VOICE_VOICES_BYTES,
        disk: disk - VOICE_SPEECH_BYTES,
        needed: disk - here + SPARE_BYTES,
        seconds: usual_seconds(&[StageId::Voice]),
    })
}

/// Whether the launcher can set the voice up here.
pub fn has_step(root: &Path) -> bool {
    matches!(read_text(&root.join(STEP_VOICE.file)), FileText::Text(text) if text.contains(STEP_WORD))
}

/// The step takes an archive apart right now, beside the place of the engine: `voice\<archive>.unpack`, put in place by one renaming. Ended
/// in the middle it only leaves work to be done again - but it is seconds, so it is let finish.
pub fn unpacks(root: &Path, phase: PhaseId) -> bool {
    let there = |file: &str| root.join(file).is_file();
    match phase {
        // An archive that stayed from a run that broke off means nothing when the next file is on its way.
        PhaseId::VoiceEngine => there(ENGINE_ARCHIVE) && !there(FILES[1]) && !has_part(&root.join(VOICE_ENGINE_FOLDER)),
        PhaseId::VoiceSpeech => there(SPEECH_ARCHIVE),
        _ => false,
    }
}

#[derive(Debug, Clone, Copy, PartialEq, Eq, Serialize)]
#[serde(rename_all = "camelCase")]
pub enum Engines {
    Ready,
    /// An unfinished download, or some of the files.
    Partial,
    None,
}

pub fn engines(root: &Path) -> Engines {
    match count(root) {
        there if there == FILES.len() => Engines::Ready,
        0 if !has_part(&root.join(FOLDER)) => Engines::None,
        _ => Engines::Partial,
    }
}

/// What is known of the helper of this folder: the program in the black window.
#[derive(Debug, Clone, PartialEq, Eq, Serialize)]
#[serde(tag = "kind", rename_all = "camelCase")]
pub enum Helper {
    Off,
    /// Windows asks for the rights, or the helper is being built.
    Asking,
    Works,
    /// The player has said "no" to Windows.
    Refused,
    Failed { failure: StepFailure },
}

/// Why the voice cannot be turned on now. That the world sleeps is none of these: the helper waits for it by itself.
#[derive(Debug, Clone, Copy, PartialEq, Eq, Serialize)]
#[serde(rename_all = "camelCase")]
pub enum VoiceLock {
    /// The project is older than its voice.
    NoFile,
    Updating,
    /// Step 25 works or is to come.
    Loading,
    NotReady,
}

/// The part of the answer about the voice.
#[derive(Debug, Clone, PartialEq, Eq, Serialize)]
pub struct VoiceView {
    pub engines: Engines,
    pub helper: Helper,
    pub locked: Option<VoiceLock>,
    /// The guide of the companions is there to be opened.
    pub guide: bool,
}

/// `updating` - a step changes the server, and the files of the project with it; `loading` - step 25 works or is to come, for this launcher
/// or not.
pub fn look(root: &Path, updating: bool, loading: bool, helper: Helper) -> VoiceView {
    let engines = engines(root);
    let locked = if !root.join(START).is_file() {
        Some(VoiceLock::NoFile)
    } else if updating {
        Some(VoiceLock::Updating)
    } else if loading {
        Some(VoiceLock::Loading)
    } else {
        (engines != Engines::Ready).then_some(VoiceLock::NotReady)
    };
    VoiceView { engines, helper, locked, guide: guide(root).is_some() }
}

pub fn guide(root: &Path) -> Option<std::path::PathBuf> {
    GUIDES.iter().map(|name| root.join(name)).find(|file| file.is_file())
}

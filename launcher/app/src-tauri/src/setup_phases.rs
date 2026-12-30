// The stages of what the launcher sets up, the phases of each and what the steps of setup\ say on the screen when one begins. The steps
// are not changed for the launcher, so their words are repeated here; the test the_words_of_the_steps compares them with the files.

use serde::Serialize;

use crate::video_card::Build;

#[derive(Debug, Clone, Copy, PartialEq, Eq, Serialize)]
#[serde(rename_all = "camelCase")]
pub enum StageId {
    /// Whether the new version fits this folder, before anything is touched.
    Look,
    Asleep,
    Download,
    Replace,
    Core,
    Database,
    Schema,
    Bots,
    Geodata,
    /// The geodata when the player has brought none: step 36 downloads it.
    GeodataGet,
    /// Step 39: the bots of the new world are ordered. The last one of the server.
    Population,
    /// Step 35: the world of now is set aside, whole.
    Aside,
    /// Step 32 once more: an empty database in the place of the one set aside.
    NewDatabase,
    /// Step 35: the copy and the world of now change places.
    Swap,
    /// Step 35: the new world is complete, and only one copy stays.
    Seal,
    /// The core as of `Core`, and its source files are downloaded anew before it.
    CoreFresh,
    /// The bot AI model, by the build of its engine. For the page they are one: it has the words of the phases.
    #[serde(rename = "llm")]
    LlmCuda,
    #[serde(rename = "llm")]
    LlmVulkan,
    #[serde(rename = "llm")]
    LlmCpu,
    /// The game itself, downloaded by step 37.
    Client,
    /// The engines of the voice helper: step 25. The last of all, always.
    Voice,
}

impl StageId {
    pub fn is_llm(self) -> bool {
        matches!(self, Self::LlmCuda | Self::LlmVulkan | Self::LlmCpu)
    }

    /// No server is touched by it: the world is open beside it, and one stage of these does not wait for the good end of another.
    pub fn is_aside(self) -> bool {
        self.is_llm() || matches!(self, Self::Client | Self::Voice)
    }

    pub fn of_build(build: Build) -> Self {
        match build {
            Build::Cuda => Self::LlmCuda,
            Build::Vulkan => Self::LlmVulkan,
            Build::Cpu => Self::LlmCpu,
        }
    }
}

#[derive(Debug, Clone, Copy, PartialEq, Eq, Serialize)]
#[serde(rename_all = "camelCase")]
pub enum PhaseId {
    Look,
    Asleep,
    Checks,
    Git,
    Java,
    Ant,
    Mobius,
    Build,
    DbDownload,
    DbUnpack,
    DbMake,
    UnpackServer,
    DbRoot,
    DbImport,
    Sources,
    Hooks,
    Compile,
    Deploy,
    Rules,
    Geodata,
    GeoDownload,
    GeoUnpack,
    GeoInstall,
    Fetch,
    Snapshot,
    Check,
    LlmCard,
    LlmEngine,
    /// The libraries of NVIDIA, a download of their own.
    LlmLibraries,
    LlmModel,
    LlmTest,
    ClientDownload,
    ClientUnpack,
    /// The unpacked folder gets its name.
    ClientPlace,
    /// The repairs of the game: steps 22, 13 and 26.
    ClientFiles,
    /// What hears the player, what speaks, and the two voices.
    VoiceEngine,
    VoiceSpeech,
    VoiceVoices,
    StopDatabase,
    DataAside,
    BotsAside,
    CheckCopy,
    WorldAside,
    PutBack,
    CheckWorld,
    LastCopy,
    Population,
}

impl PhaseId {
    /// The step may be ended here and nothing is spoiled: what is downloaded or unpacked now is made once more, or goes on from where it was.
    /// Not where a folder gets its name, where the files of the game are changed, and where a test is about to end by itself.
    pub fn may_be_stopped(self) -> bool {
        matches!(
            self,
            Self::LlmEngine
                | Self::LlmLibraries
                | Self::LlmModel
                | Self::ClientDownload
                | Self::ClientUnpack
                | Self::VoiceEngine
                | Self::VoiceSpeech
                | Self::VoiceVoices
        )
    }
}

/// The file that grows while it is downloaded, from the project folder.
#[derive(Debug, Clone, Copy, PartialEq, Eq)]
pub enum Growing {
    File(&'static str),
    /// The `*.part` of a folder.
    Parts(&'static str),
    /// Those of them whose names begin so: the archive of the geodata may become another one (step 36), and its bar must not stand still
    /// for that.
    Named { folder: &'static str, start: &'static str },
    /// All the files of a folder together, each with its `*.part1` / `*.part2` (step 25: one part for every address it tries).
    Whole(&'static str),
}

#[derive(Debug, Clone, Copy, PartialEq, Eq)]
pub struct Load {
    pub file: Growing,
    /// None - the size is not known before the end.
    pub total: Option<u64>,
}

#[derive(Debug, PartialEq, Eq)]
pub struct Phase {
    pub id: PhaseId,
    /// It begins when a line of the screen begins with one of these. The first phase of a step begins with the step.
    pub marks: &'static [&'static str],
    /// Usual seconds, on the computer of the owner.
    pub seconds: u64,
    pub load: Option<Load>,
}

impl Phase {
    /// Only when there is no Git on the computer.
    pub fn optional(&self) -> bool {
        self.id == PhaseId::Git
    }
}

const fn phase(id: PhaseId, marks: &'static [&'static str], seconds: u64) -> Phase {
    Phase { id, marks, seconds, load: None }
}

const fn download(id: PhaseId, marks: &'static [&'static str], seconds: u64, file: Growing, total: Option<u64>) -> Phase {
    Phase { id, marks, seconds, load: Some(Load { file, total }) }
}

/// Of step 01. The Java it takes is the newest one there is, so its size is not known.
pub const ANT_BYTES: u64 = 10_413_759;
/// -ArchiveBytes of steps 28 and 32.
pub const GIT_BYTES: u64 = 52_686_313;
pub const MARIADB_BYTES: u64 = 106_623_921;
const GIT_FILES: Growing = Growing::Parts(r"backup\git");
/// The downloads of step 08: the archives of the engine by its build, and the model.
const CUDA_BYTES: u64 = 279_764_740;
const CUDA_LIBRARIES_BYTES: u64 = 391_443_627;
const VULKAN_BYTES: u64 = 37_347_306;
const CPU_BYTES: u64 = 24_409_699;
const MODEL_BYTES: u64 = 2_497_280_256;
const LLM_FILES: Growing = Growing::Parts(r"backup\llm");

/// -ArchiveBytes of steps 36 and 37.
pub const GEODATA_BYTES: u64 = 278_218_177;
pub const CLIENT_BYTES: u64 = 3_949_922_537;
const LOADS: &str = r"backup\download";
pub const CLIENT_PART: &str = r"backup\download\client.zip.part";

/// Of step 25, which tells no sizes: as the wizard counts them for the player, about 640 MB in all.
pub const VOICE_ENGINE_BYTES: u64 = 490_000_000;
pub const VOICE_SPEECH_BYTES: u64 = 22_000_000;
pub const VOICE_VOICES_BYTES: u64 = 128_000_000;
/// Where it puts them.
pub const VOICE_ENGINE_FOLDER: &str = r"voice\whisper";
pub const VOICE_VOICES_FOLDER: &str = r"voice\voices";
const VOICE_UNPACKED_BYTES: u64 = 100_000_000;

/// What the steps with large downloads want to stay free.
pub const SPARE_BYTES: u64 = 524_288_000;
/// Of what comes out of the archives, as the steps count it.
pub const CLIENT_UNPACKED_BYTES: u64 = 6_584_551_188;
pub const GEODATA_UNPACKED_BYTES: u64 = 554_682_654;
pub const CUDA_UNPACKED_BYTES: u64 = 1_330_000_000;
pub const VULKAN_UNPACKED_BYTES: u64 = 105_020_189;
pub const CPU_UNPACKED_BYTES: u64 = 63_034_141;

const LOOK: &[Phase] = &[phase(PhaseId::Look, &[], 3)];
const ASLEEP: &[Phase] = &[phase(PhaseId::Asleep, &[], 45)];
const CORE: &[Phase] = &[
    phase(PhaseId::Checks, &[], 2),
    download(PhaseId::Git, &["  Git not found - running step 28"], 20, GIT_FILES, Some(GIT_BYTES)),
    download(PhaseId::Java, &["===== JDK 27"], 25, Growing::File(r"backup\download\jdk27.zip.part"), None),
    download(
        PhaseId::Ant,
        &["===== Apache Ant"],
        15,
        Growing::File(r"backup\download\apache-ant-1.10.18-bin.zip.part"),
        Some(ANT_BYTES),
    ),
    phase(PhaseId::Mobius, &["===== L2J Mobius core"], 30),
    phase(PhaseId::Build, &["===== ant build"], 95),
];
const DATABASE: &[Phase] = &[
    download(PhaseId::DbDownload, &[], 35, Growing::Parts(r"backup\mariadb"), Some(MARIADB_BYTES)),
    phase(PhaseId::DbUnpack, &["Archive: "], 5),
    phase(PhaseId::DbMake, &["Port: "], 30),
];
const SCHEMA: &[Phase] = &[
    phase(PhaseId::UnpackServer, &[], 115),
    phase(PhaseId::DbRoot, &["== 3. MariaDB root login =="], 15),
    phase(PhaseId::DbImport, &["== 7. Import SQL schema =="], 25),
];
const BOTS: &[Phase] = &[
    // The words are those of the update, which runs step 09 itself.
    phase(PhaseId::Sources, &["== Step 09: rebuild"], 4),
    phase(PhaseId::Hooks, &["== 3. Hooks =="], 3),
    phase(PhaseId::Compile, &["== 5. Ant build =="], 100),
    phase(PhaseId::Deploy, &["== 6. Deploy jars =="], 10),
    phase(PhaseId::Rules, &["== 8. Server rules"], 5),
];
const GEODATA: &[Phase] = &[phase(PhaseId::Geodata, &[], 15)];
const GEODATA_GET: &[Phase] = &[
    phase(PhaseId::Checks, &["== 1. Checks =="], 2),
    download(
        PhaseId::GeoDownload,
        &["== 2. Download =="],
        35,
        Growing::Named { folder: LOADS, start: "geodata_src." },
        Some(GEODATA_BYTES),
    ),
    phase(PhaseId::GeoUnpack, &["== 3. Unpack =="], 4),
    phase(PhaseId::GeoInstall, &["== 4. Install =="], 5),
];
const CLIENT: &[Phase] = &[
    phase(PhaseId::Checks, &["== 1. Checks =="], 2),
    download(PhaseId::ClientDownload, &["== 2. Download =="], 490, Growing::File(CLIENT_PART), Some(CLIENT_BYTES)),
    phase(PhaseId::ClientUnpack, &["== 3. Unpack =="], 165),
    phase(PhaseId::ClientPlace, &["== 4. Put in place =="], 2),
    phase(PhaseId::ClientFiles, &["== 5. Game files =="], 8),
];
const VOICE: &[Phase] = &[
    download(
        PhaseId::VoiceEngine,
        &["== 1. Speech recognition"],
        65,
        Growing::Whole(VOICE_ENGINE_FOLDER),
        Some(VOICE_ENGINE_BYTES),
    ),
    // Its archive lies among the settings of the voice: the clock is enough for so little.
    phase(PhaseId::VoiceSpeech, &["== 2. Speech: piper"], 6),
    download(PhaseId::VoiceVoices, &["== 3. Voices =="], 20, Growing::Whole(VOICE_VOICES_FOLDER), Some(VOICE_VOICES_BYTES)),
];
const POPULATION: &[Phase] = &[phase(PhaseId::Population, &[], 3)];
// Step 35 moves folders by their names: seconds, however large the world is.
const ASIDE: &[Phase] = &[
    phase(PhaseId::Checks, &["== 1. Checks =="], 3),
    phase(PhaseId::StopDatabase, &["== 2. Stop the database =="], 5),
    phase(PhaseId::DataAside, &["== 3. Set the database aside =="], 2),
    phase(PhaseId::BotsAside, &["== 4. Set the bots' files aside =="], 2),
    phase(PhaseId::CheckCopy, &["== 5. Check the copy =="], 3),
];
const NEW_DATABASE: &[Phase] = &[phase(PhaseId::Checks, &[], 3), phase(PhaseId::DbMake, &["Port: "], 30)];
const SWAP: &[Phase] = &[
    phase(PhaseId::Checks, &["== 1. Checks =="], 3),
    phase(PhaseId::StopDatabase, &["== 2. Stop the database =="], 5),
    phase(PhaseId::WorldAside, &["== 3. Set the present world aside =="], 2),
    phase(PhaseId::PutBack, &["== 4. Put the copy back =="], 2),
    phase(PhaseId::CheckWorld, &["== 5. Check the world =="], 3),
];
const SEAL: &[Phase] = &[phase(PhaseId::Checks, &["== 1. Checks =="], 2), phase(PhaseId::LastCopy, &["== 2. The last copy =="], 5)];
const DOWNLOAD: &[Phase] = &[
    download(PhaseId::Git, &["Git not found - running step 28"], 20, GIT_FILES, Some(GIT_BYTES)),
    phase(PhaseId::Fetch, &["Downloading branch "], 25),
];
const REPLACE: &[Phase] = &[
    phase(PhaseId::Snapshot, &["== Snapshot and switch", "== Leftovers"], 10),
    phase(PhaseId::Check, &["== Check =="], 5),
];

const LLM_CARD: Phase = phase(PhaseId::LlmCard, &["== 1. Video card =="], 2);
const LLM_MODEL: Phase = download(
    PhaseId::LlmModel,
    &["== 3. Model =="],
    330,
    Growing::File(r"llm\models\Qwen3-4B-Q4_K_M.gguf.part"),
    Some(MODEL_BYTES),
);
const LLM_TEST: Phase = phase(PhaseId::LlmTest, &["== 4. Test =="], 40);

const fn llm_engine(seconds: u64, bytes: u64) -> Phase {
    download(PhaseId::LlmEngine, &["== 2. Engine =="], seconds, LLM_FILES, Some(bytes))
}

const LLM_CUDA: &[Phase] = &[
    LLM_CARD,
    llm_engine(40, CUDA_BYTES),
    download(PhaseId::LlmLibraries, &["Downloading cudart-"], 55, LLM_FILES, Some(CUDA_LIBRARIES_BYTES)),
    LLM_MODEL,
    LLM_TEST,
];
const LLM_VULKAN: &[Phase] = &[LLM_CARD, llm_engine(8, VULKAN_BYTES), LLM_MODEL, LLM_TEST];
const LLM_CPU: &[Phase] = &[LLM_CARD, llm_engine(6, CPU_BYTES), LLM_MODEL, LLM_TEST];

pub fn phases(stage: StageId) -> &'static [Phase] {
    match stage {
        StageId::Look => LOOK,
        StageId::Asleep => ASLEEP,
        StageId::Download => DOWNLOAD,
        StageId::Replace => REPLACE,
        StageId::Core | StageId::CoreFresh => CORE,
        StageId::Database => DATABASE,
        StageId::Schema => SCHEMA,
        StageId::Bots => BOTS,
        StageId::Geodata => GEODATA,
        StageId::GeodataGet => GEODATA_GET,
        StageId::Population => POPULATION,
        StageId::Aside => ASIDE,
        StageId::NewDatabase => NEW_DATABASE,
        StageId::Swap => SWAP,
        StageId::Seal => SEAL,
        StageId::LlmCuda => LLM_CUDA,
        StageId::LlmVulkan => LLM_VULKAN,
        StageId::LlmCpu => LLM_CPU,
        StageId::Client => CLIENT,
        StageId::Voice => VOICE,
    }
}

/// The usual time of the stages; the download of Git is not in it.
pub fn usual_seconds(stages: &[StageId]) -> u64 {
    stages.iter().flat_map(|stage| phases(*stage)).filter(|phase| !phase.optional()).map(|phase| phase.seconds).sum()
}

/// Of the whole download of the stage.
pub fn download_bytes(stage: StageId) -> u64 {
    phases(stage).iter().filter_map(|phase| phase.load?.total).sum()
}

/// What the stage takes of the disk at most, its download with it; without SPARE_BYTES. The steps of the server do not count it, so theirs
/// are rough: of the folder of the owner, rounded up.
pub fn disk_bytes(stage: StageId) -> u64 {
    const MB: u64 = 1_000_000;
    let unpacked = match stage {
        StageId::Core | StageId::CoreFresh => return 1_200 * MB,
        StageId::Database | StageId::NewDatabase => return 600 * MB,
        StageId::Schema => return 200 * MB,
        StageId::Bots => return 100 * MB,
        StageId::Geodata => return GEODATA_UNPACKED_BYTES,
        StageId::GeodataGet => GEODATA_UNPACKED_BYTES,
        StageId::LlmCuda => CUDA_UNPACKED_BYTES,
        StageId::LlmVulkan => VULKAN_UNPACKED_BYTES,
        StageId::LlmCpu => CPU_UNPACKED_BYTES,
        StageId::Client => CLIENT_UNPACKED_BYTES,
        StageId::Voice => VOICE_SPEECH_BYTES + VOICE_UNPACKED_BYTES,
        _ => 0,
    };
    download_bytes(stage) + unpacked
}

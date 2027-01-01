// Invented states of the page "Setup" for demo.ts (development only): ?demo=installing&screen=setup. The buttons work too: the work goes
// by a clock of its own. &update=latest | newer | noGit | noAnswer | noBranch | closed - what GitHub answers of the project; of an archive
// (updateZip, updateInterruptedZip) - latest | newer | older | unknown | noBranch | noAnswer | noCurl | refused | closed,
// &launcher=latest | newer | trial | noPage | noCurl | noAnswer | refused - of the launcher.
import type { AdminView } from "./admins";
import { isAside, which, type Which } from "./aside";
import type { ClientOffer, ClientView } from "./client";
import type { Core, InstallPlan, Job, JobEnd, JobKind, LlmOffer, LlmSwitch, PhaseId, ProjectState, RepairKind, RepairOffer, Repairs, RepairWork, Setup, StageId, StageView, StepFailure, UpdateAnswer, Verdict } from "./project";
import { isRepair } from "./repair";
import type { PopulationView, Waves } from "./population";
import type { VoiceOffer, VoiceView } from "./voice";

const SHA = "4f1c0a9e2b7d4f1c0a9e2b7d4f1c0a9e2b7d4f1c";
const TIP = "b81d5c3e6f0ab81d5c3e6f0ab81d5c3e6f0ab81d";
const MB = 2 ** 20;

/** A computer with a card for the bot AI model, with an old card, without one, and one Windows says nothing of. */
export const STRONG: LlmOffer = { card: "NVIDIA GeForce RTX 3060", memory: 12 * 2 ** 30, build: "cuda", weak: null, bytes: 3_168_488_623, needed: 5_500_000_000, seconds: 467 };
const OLD_CARD: LlmOffer = { card: "NVIDIA GeForce GTX 1050", memory: 2 * 2 ** 30, build: "cpu", weak: "memory", bytes: 2_521_689_955, needed: 4_200_000_000, seconds: 378 };
const NO_CARD: LlmOffer = { ...OLD_CARD, card: null, memory: null, weak: "noCard" };
const UNKNOWN_CARD: LlmOffer = { ...NO_CARD, weak: "unknown" };

export const IN_PLACE: InstallPlan = { stages: [], seconds: 0, needed: 0, geodata: null, closed: null, llm: null, client: null, voice: null };
const NO_MODEL: InstallPlan = { ...IN_PLACE, llm: STRONG };
const ON_MAIN: Setup["folder"] = { kind: "git", branch: "main", sha: SHA, channel: true };

const offer = (seconds: number, ids: StageId[], closed: RepairOffer["closed"] = null): RepairOffer => ({ stages: ids, seconds, closed });

/** Every work of "Repair" is open, and a copy of a world is there. */
const REPAIRS: Repairs = {
	access: offer(155, ["schema"]),
	reset: offer(210, ["aside", "newDatabase", "schema", "seal"]),
	return: offer(177, ["swap", "schema", "seal"]),
	rebuild: offer(122, ["bots"]),
	rebuildFresh: offer(309, ["coreFresh", "bots"]),
	buildFailed: false,
	copy: { time: Date.UTC(2026, 11, 28, 10, 15), bytes: 1.24 * 2 ** 30, version: "2026.12.20" },
	copyFolder: "backup\\reset_20261228_101500",
	nowHalf: false,
	rebuildLosesCopy: false,
	freshLosesCopy: false,
	pending: null,
};

/** Closed for all alike, but the rebuild may differ. */
function closedRepairs(closed: RepairOffer["closed"], changes: Partial<Repairs> = {}): Repairs {
	const { access, reset, return: back, rebuild, rebuildFresh } = REPAIRS;
	return { ...REPAIRS, access: { ...access, closed }, reset: { ...reset, closed }, return: back && { ...back, closed }, rebuild: { ...rebuild, closed }, rebuildFresh: { ...rebuildFresh, closed }, ...changes };
}

/** Everything is in place, nothing goes on. The game has demos of its own (demoClient.ts). */
export const SETUP_READY: Setup = {
	job: null,
	last: null,
	install: IN_PLACE,
	repair: REPAIRS,
	folder: ON_MAIN,
	unfinished: false,
	needsSleep: false,
	closed: null,
};

const UPDATED_FOLDER: Setup["folder"] = { kind: "git", branch: "main", sha: TIP, channel: true };
/** The bot AI model is not here, the launcher can bring it. */
export const SETUP_NO_MODEL: Setup = { ...SETUP_READY, install: NO_MODEL };

export function stages(...rows: [StageId, StageView["state"], number | null][]): StageView[] {
	return rows.map(([id, state, seconds]) => ({ id, state, seconds }));
}

export function job(kind: JobKind, percent: number, seconds: number, now: Partial<Job["now"]> & { phase: PhaseId }, views: StageView[]): Job {
	return { kind, background: false, percent, asidePercent: null, seconds, now: { bytes: null, total: null, slow: false, ...now }, stages: views, canStop: false, stopping: false, stopFailed: null };
}

/** The bot AI model comes, and the game goes on beside it. */
export function beside(kind: "install" | "llm" | "client" | "voice", percent: number, asidePercent: number, seconds: number, views: StageView[]): Job {
	const now = { phase: "llmModel", bytes: 1_010 * MB, total: 2_497_280_256 } as const;
	return { ...job(kind, percent, seconds, now, views), background: true, asidePercent, canStop: true };
}

/** As the core tells it (src-tauri\src\client_plan.rs). */
export const GAME_OFFER: ClientOffer = { bytes: 3_949_922_537, disk: 6_584_551_188, needed: 11_034_473_725, seconds: 660 };
export const VOICE_OFFER: VoiceOffer = { bytes: 640 * MB, disk: 1_010 * MB, needed: 1_750 * MB, seconds: 130 };
export const FRESH: InstallPlan = { stages: ["core", "database", "schema", "bots", "geodataGet"], seconds: 575, needed: 2_932_900_831, geodata: "download", closed: null, llm: STRONG, client: GAME_OFFER, voice: VOICE_OFFER };
const REBUILD: InstallPlan = { stages: ["bots"], seconds: 122, needed: 100_000_000, geodata: null, closed: null, llm: null, client: null, voice: null };
/** The database is made to the end, the step with the tables fell. */
const HALF: InstallPlan = { stages: ["schema", "bots", "geodataGet"], seconds: 292, needed: 1_132_900_831, geodata: "download", closed: null, llm: STRONG, client: GAME_OFFER, voice: VOICE_OFFER };

export const BARE: Partial<Verdict> = {
	world: "blocked",
	ready: false,
	clientReady: false,
	action: "install",
	blocking: ["core", "database", "bots"],
	remarks: ["geodataNone", "llm"],
	partsReady: 0,
};
export const ASLEEP: Partial<Verdict> = { tone: "quiet", action: "wake" };
/** The server is set up without the bot AI model, and the game is left to the wizard. */
const INSTALLED_WITHOUT_GAME: Partial<Verdict> = { ...ASLEEP, world: "playable", clientReady: false, remarks: ["llm"] };
export const AWAKE: Partial<Verdict> = { world: "running", tone: "ok", action: "play" };
const INSTALLING: Partial<Verdict> = { ...BARE, world: "installing", tone: "quiet", action: null };
const UPDATING: Partial<Verdict> = { world: "updating", tone: "quiet" };

export const INSTALLED = stages(["core", "done", 171], ["database", "done", 74], ["schema", "done", 149], ["bots", "done", 118], ["geodataGet", "done", 39]);
/** The update that ended before anything was done: only the look at the new version. */
const LOOKED = stages(["look", "failed", 6], ["asleep", "waiting", null], ["download", "waiting", null], ["replace", "waiting", null], ["bots", "waiting", null]);
const UPDATED = stages(["asleep", "done", 38], ["download", "done", 21], ["replace", "done", 14], ["bots", "done", 126]);

export const LLM_FAILURE: StepFailure = {
	kind: "failed",
	details: "SETUP 08 FAILED: the download of Qwen3-4B-Q4_K_M.gguf broke off (curl 28: Operation too slow). Run this step again: it goes on from the same place.",
};
const LLM_TEST_FAILED = "SETUP 08 FAILED: the model did not answer in 180 seconds, see llm\\logs.";
const LLM_TRIED: JobEnd = {
	kind: "install",
	result: { kind: "failed", stage: "llm", failure: LLM_FAILURE },
	also: [], population: null,
	stages: [...INSTALLED, ...stages(["llm", "failed", 214])],
	seconds: 739,
};
export const WITHOUT_MODEL: Partial<Verdict> = { ...ASLEEP, world: "playable", remarks: ["llm"] };

const REPAIRING: Partial<Verdict> = { world: "repairing", tone: "quiet", action: null };
const HALF_WORLD: Partial<Verdict> = { world: "halfWorld", tone: "attention", action: null };
/** The world is set aside, and the new one is not made. */
const HALF_RESET: Repairs = closedRepairs("halfWorld", { pending: "reset", reset: offer(195, ["newDatabase", "schema", "seal"]), return: offer(177, ["swap", "schema", "seal"]) });
const RESET_STAGES = stages(["aside", "done", 14], ["newDatabase", "failed", 9], ["schema", "waiting", null], ["seal", "waiting", null]);
const RESET_FAILURE: StepFailure = { kind: "failed", details: "SETUP 32 FAILED: the port 3316 is taken by another program." };
/** Of the folders where nothing is installed. */
export const NO_REPAIRS: Repairs = closedRepairs("notInstalled", { return: null, copy: null });

export interface SetupDemo {
	setup: Setup;
	verdict: Partial<Verdict>;
	/** Of the bot AI model; without it - by the plan: what is offered is not here. */
	llm?: Partial<LlmSwitch>;
	/** Of the game; without it - it is here, or it is on its way and the like: by the verdict. */
	client?: Partial<ClientView>;
	/** Without them - by the plan and by the world (demoVoice.ts). */
	voice?: Partial<VoiceView>;
	admins?: Partial<AdminView>;
	/** Without it the world is settled already (demoPopulation.ts). */
	population?: Partial<PopulationView>;
	/** Nothing is installed; the world works. */
	parts?: "none" | "works";
}

export const SETUP_DEMOS: Record<string, SetupDemo> = {
	/** The terrain map from the network, the ticks of the model and of the game. */
	installFresh: { setup: { ...SETUP_READY, install: FRESH }, verdict: BARE, parts: "none" },
	/** Step 36 was stopped while it put the maps in their place. */
	installGeodataCut: { setup: { ...SETUP_READY, install: { ...IN_PLACE, stages: ["geodataGet"], seconds: 39, needed: 832_900_831, geodata: "download" } }, verdict: { ...ASLEEP, world: "playable", remarks: ["geodataCut"] } },
	/** The archive of the terrain map lies in geodata_src. */
	installZip: { setup: { ...SETUP_READY, install: { ...FRESH, stages: ["core", "database", "schema", "bots", "geodata"], geodata: "zip" } }, verdict: BARE, parts: "none" },
	installOldCard: { setup: { ...SETUP_READY, install: { ...FRESH, llm: OLD_CARD } }, verdict: BARE, parts: "none" },
	installNoCard: { setup: { ...SETUP_READY, install: { ...FRESH, llm: NO_CARD } }, verdict: BARE, parts: "none" },
	installCardUnknown: { setup: { ...SETUP_READY, install: { ...FRESH, llm: UNKNOWN_CARD } }, verdict: BARE, parts: "none" },
	/** The bots are to be built anew, and there is no model. */
	installRebuildLlm: { setup: { ...SETUP_READY, install: { ...REBUILD, llm: STRONG } }, verdict: { ...ASLEEP, world: "playable", remarks: ["botsStale", "llm"] } },
	/** The server is in place, the model comes: the world can be woken. */
	llmBeside: {
		setup: { ...SETUP_NO_MODEL, closed: "busy", job: beside("install", 77.4, 50.8, 762, [...INSTALLED, ...stages(["llm", "running", 237])]) },
		verdict: { ...WITHOUT_MODEL, clientReady: true },
	},
	/** The same in the middle of the game. */
	llmBesideWorld: {
		setup: { ...SETUP_NO_MODEL, closed: "busy", job: beside("llm", 50.8, 50.8, 237, stages(["llm", "running", 237])) },
		verdict: { ...AWAKE, remarks: ["llm"] },
		parts: "works",
	},
	/** The same without the game itself, and with the model alone while there is no server. */
	llmBesideNoClient: {
		setup: { ...SETUP_NO_MODEL, closed: "busy", job: beside("install", 77.4, 50.8, 762, [...INSTALLED, ...stages(["llm", "running", 237])]) },
		verdict: INSTALLED_WITHOUT_GAME,
	},
	llmBesideNoServer: {
		setup: { ...SETUP_READY, install: FRESH, closed: "busy", job: beside("llm", 50.8, 50.8, 237, stages(["llm", "running", 237])) },
		verdict: { ...BARE, action: null },
		parts: "none",
	},
	/** The wizard brings the model, or a launcher that left no word of it. */
	llmElsewhere: { setup: { ...SETUP_NO_MODEL, closed: "llmElsewhere" }, verdict: WITHOUT_MODEL },
	llmElsewhereNoServer: { setup: { ...SETUP_READY, install: FRESH, closed: "llmElsewhere" }, verdict: { ...BARE, action: null }, parts: "none" },
	/** Its files are here already, the step is at their test, and the player is in the game. */
	llmElsewhereWorld: { setup: { ...SETUP_READY, closed: "llmElsewhere" }, verdict: AWAKE, parts: "works" },
	/** The installation goes on, the model is its last stage. */
	llmWaits: {
		setup: {
			...SETUP_READY,
			install: FRESH,
			closed: "busy",
			job: job("install", 22.4, 203, { phase: "dbDownload", bytes: 34 * MB, total: 106_623_921 }, stages(["core", "done", 171], ["database", "running", 32], ["schema", "waiting", null], ["bots", "waiting", null], ["geodataGet", "waiting", null], ["llm", "waiting", null])),
		},
		verdict: INSTALLING,
		parts: "none",
	},
	/** The server came out, the model did not. */
	llmFailed: { setup: { ...SETUP_NO_MODEL, last: LLM_TRIED }, verdict: WITHOUT_MODEL },
	llmFailedAlone: {
		setup: { ...SETUP_NO_MODEL, last: { ...LLM_TRIED, kind: "llm", stages: stages(["llm", "failed", 214]), seconds: 214 } },
		verdict: WITHOUT_MODEL,
	},
	/** The files of the model came, their test did not go well: "Repeat" and the switch. */
	llmFailedTest: {
		setup: { ...SETUP_NO_MODEL, last: { ...LLM_TRIED, result: { kind: "failed", stage: "llm", failure: { ...LLM_FAILURE, details: LLM_TEST_FAILED } } } },
		verdict: ASLEEP,
		llm: { installed: true },
	},
	llmDone: { setup: { ...SETUP_READY, last: { kind: "llm", also: [], population: null, result: { kind: "done", changed: false }, stages: stages(["llm", "done", 452]), seconds: 452 } }, verdict: ASLEEP },
	/** "Intelligence", the models on this computer. */
	llmNone: { setup: SETUP_NO_MODEL, verdict: WITHOUT_MODEL },
	llmNoneOldCard: { setup: { ...SETUP_READY, install: { ...IN_PLACE, llm: OLD_CARD } }, verdict: WITHOUT_MODEL },
	llmNoneNoCard: { setup: { ...SETUP_READY, install: { ...IN_PLACE, llm: NO_CARD } }, verdict: WITHOUT_MODEL },
	/** Not here and switched off. */
	llmNoneOff: { setup: SETUP_NO_MODEL, verdict: ASLEEP, llm: { on: false } },
	/** An older version of the project: its step is only for the wizard. */
	llmNoStep: { setup: SETUP_READY, verdict: { ...WITHOUT_MODEL, remarks: ["llmWizard"] }, llm: { installed: false, locked: "noStep" } },
	llmOn: { setup: SETUP_READY, verdict: ASLEEP },
	llmOff: { setup: SETUP_READY, verdict: ASLEEP, llm: { on: false } },
	/** Switched off while it works: it works until the world sleeps. */
	llmOffLater: { setup: SETUP_READY, verdict: AWAKE, parts: "works", llm: { on: false } },
	/** Switched off, and the world works without it. */
	llmOffWorld: { setup: SETUP_READY, verdict: AWAKE, llm: { on: false } },
	/** The switch fails. */
	llmStepError: { setup: SETUP_READY, verdict: ASLEEP },
	llmSwitchNoStep: { setup: SETUP_READY, verdict: ASLEEP, llm: { locked: "noStep" } },
	/** "Repair" of the page "Diagnostics": &screen=diagnostics. */
	repairReady: { setup: SETUP_READY, verdict: ASLEEP },
	repairNoCopy: { setup: { ...SETUP_READY, repair: { ...REPAIRS, return: null, copy: null } }, verdict: ASLEEP },
	repairBadCopy: { setup: { ...SETUP_READY, repair: { ...REPAIRS, return: offer(177, ["swap", "schema", "seal"], "copyCore") } }, verdict: ASLEEP },
	repairNowHalf: { setup: { ...SETUP_READY, repair: { ...REPAIRS, nowHalf: true } }, verdict: ASLEEP },
	repairNewCore: { setup: { ...SETUP_READY, repair: { ...REPAIRS, rebuild: offer(309, ["coreFresh", "bots"]), rebuildLosesCopy: true, freshLosesCopy: true } }, verdict: ASLEEP },
	repairFreshCore: { setup: { ...SETUP_READY, repair: { ...REPAIRS, buildFailed: true, freshLosesCopy: true } }, verdict: ASLEEP },
	repairHalfCopy: { setup: { ...SETUP_READY, repair: { ...REPAIRS, return: offer(177, ["swap", "schema", "seal"], "copyHalf") } }, verdict: ASLEEP },
	repairAwake: { setup: { ...SETUP_READY, needsSleep: true }, verdict: AWAKE, parts: "works" },
	/** The database is a service of Windows. */
	repairSystem: {
		setup: { ...SETUP_READY, repair: { ...closedRepairs("system"), return: null, copy: null, rebuild: REPAIRS.rebuild, rebuildFresh: REPAIRS.rebuildFresh } },
		verdict: ASLEEP,
	},
	repairBuildFailed: {
		setup: { ...SETUP_READY, install: REBUILD, repair: { ...REPAIRS, buildFailed: true } },
		verdict: { ...ASLEEP, world: "playable", remarks: ["botsStale"] },
	},
	repairing: {
		setup: {
			...SETUP_READY,
			closed: "busy",
			job: job("reset", 34.8, 71, { phase: "unpackServer" }, stages(["aside", "done", 14], ["newDatabase", "done", 31], ["schema", "running", 26], ["seal", "waiting", null])),
		},
		verdict: REPAIRING,
	},
	repairDone: {
		setup: { ...SETUP_READY, last: { kind: "reset", also: [], population: null, result: { kind: "done", changed: true }, stages: stages(["aside", "done", 14], ["newDatabase", "done", 31], ["schema", "done", 149], ["seal", "done", 6]), seconds: 200 } },
		verdict: { ...ASLEEP, world: "ready" },
	},
	repairFailed: {
		setup: { ...SETUP_READY, repair: HALF_RESET, last: { kind: "reset", also: [], population: null, result: { kind: "failed", stage: "newDatabase", failure: RESET_FAILURE }, stages: RESET_STAGES, seconds: 23 } },
		verdict: HALF_WORLD,
	},
	/** The computer was turned off in the middle, and the launcher was opened again later. */
	repairHalf: { setup: { ...SETUP_READY, repair: HALF_RESET }, verdict: HALF_WORLD },
	repairStrange: { setup: { ...SETUP_READY, repair: closedRepairs("strange", { pending: "strange", return: null, copy: null, rebuild: offer(122, ["bots"], "strange") }) }, verdict: HALF_WORLD },
	installRebuild: {
		setup: { ...SETUP_READY, install: REBUILD },
		verdict: { ...ASLEEP, world: "playable", remarks: ["botsStale"] },
	},
	installNoGeodata: { setup: { ...SETUP_READY, install: { ...IN_PLACE, geodata: "none" } }, verdict: { ...ASLEEP, world: "playable", remarks: ["geodataNone"] } },
	installing: {
		setup: {
			...SETUP_READY,
			install: FRESH,
			closed: "busy",
			job: job(
				"install",
				41.6,
				203,
				{ phase: "dbDownload", bytes: 34 * MB, total: 106_623_921 },
				stages(["core", "done", 171], ["database", "running", 32], ["schema", "waiting", null], ["bots", "waiting", null], ["geodataGet", "waiting", null]),
			),
		},
		verdict: INSTALLING,
		parts: "none",
	},
	installSlow: {
		setup: {
			...SETUP_READY,
			install: FRESH,
			closed: "busy",
			job: job(
				"install",
				12.4,
				382,
				{ phase: "java", bytes: 57 * MB, slow: true },
				stages(["core", "running", 382], ["database", "waiting", null], ["schema", "waiting", null], ["bots", "waiting", null], ["geodataGet", "waiting", null]),
			),
		},
		verdict: INSTALLING,
		parts: "none",
	},
	installFailed: {
		setup: {
			...SETUP_READY,
			install: HALF,
			last: {
				kind: "install", also: [], population: null,
				result: {
					kind: "failed",
					stage: "schema",
					failure: {
						kind: "failed",
						details: "SETUP 02 FAILED: the server archive C:\\L2SinglePlayer\\L2J_Mobius\\build\\L2J_Mobius_CT_0_Interlude.zip was not found - run setup\\01_setup.bat first.",
					},
				},
				stages: stages(["core", "done", 171], ["database", "done", 74], ["schema", "failed", 3], ["bots", "waiting", null], ["geodataGet", "waiting", null]),
				seconds: 248,
			},
		},
		verdict: { ...BARE, blocking: ["database", "bots"], partsReady: 1 },
	},
	/** The project is older than the launcher: it has no step of the database in the folder. */
	installNoStep: { setup: { ...SETUP_READY, install: { ...FRESH, closed: "noStep" } }, verdict: { ...BARE, action: null }, parts: "none" },
	/** A path the server cannot be built in: the update is open all the same. */
	installBadPath: { setup: { ...SETUP_READY, install: { ...FRESH, closed: "path" } }, verdict: { ...BARE, action: null }, parts: "none" },
	installWizardDatabase: {
		setup: {
			...SETUP_READY,
			install: HALF,
			last: {
				kind: "install", also: [], population: null,
				result: { kind: "failed", stage: "schema", failure: { kind: "wizardDatabase", details: null } },
				stages: stages(["schema", "failed", 1], ["bots", "waiting", null], ["geodataGet", "waiting", null]),
				seconds: 1,
			},
		},
		verdict: { ...BARE, blocking: ["database", "bots"], partsReady: 1 },
	},
	/** The launcher was closed, and the stage that went on ended without it, or the computer was turned off. */
	installInterrupted: {
		setup: {
			...SETUP_READY,
			install: HALF,
			last: {
				kind: "install", also: [], population: null,
				result: { kind: "broken", stage: "schema" },
				stages: stages(["core", "done", 171], ["database", "done", 74], ["schema", "waiting", null], ["bots", "waiting", null], ["geodataGet", "waiting", null], ["llm", "waiting", null]),
				seconds: 245,
			},
		},
		verdict: { ...BARE, blocking: ["database", "bots"], partsReady: 1 },
	},
	llmInterrupted: {
		setup: { ...SETUP_NO_MODEL, last: { ...LLM_TRIED, result: { kind: "broken", stage: "llm" }, stages: [...INSTALLED, ...stages(["llm", "waiting", null])] } },
		verdict: WITHOUT_MODEL,
	},
	llmInterruptedAlone: {
		setup: { ...SETUP_NO_MODEL, last: { kind: "llm", also: [], population: null, result: { kind: "broken", stage: "llm" }, stages: stages(["llm", "waiting", null]), seconds: 214 } },
		verdict: WITHOUT_MODEL,
	},
	updateInterrupted: {
		setup: {
			...SETUP_READY,
			unfinished: true,
			last: { kind: "update", also: [], population: null, result: { kind: "broken", stage: "replace" }, stages: stages(["asleep", "done", 38], ["download", "done", 21], ["replace", "waiting", null], ["bots", "waiting", null]), seconds: 66 },
		},
		verdict: ASLEEP,
	},
	/** The same in a folder from an archive: its channel is asked for anew. */
	updateInterruptedZip: {
		setup: {
			...SETUP_READY,
			folder: { kind: "zip" },
			last: { kind: "update", also: [], population: null, result: { kind: "broken", stage: "download" }, stages: stages(["download", "waiting", null], ["replace", "waiting", null], ["bots", "waiting", null]), seconds: 12 },
		},
		verdict: ASLEEP,
	},
	/** The wizard sets the server up, or a launcher that left no word of it. */
	installingElsewhere: { setup: { ...SETUP_READY, install: FRESH, closed: "busy" }, verdict: { ...BARE, world: "updating", action: null }, parts: "none" },
	installDone: {
		setup: { ...SETUP_READY, last: { kind: "install", also: [], population: null, result: { kind: "done", changed: true }, stages: INSTALLED, seconds: 525 } },
		verdict: INSTALLED_WITHOUT_GAME,
	},
	updateNewer: { setup: SETUP_READY, verdict: ASLEEP },
	updateLatest: { setup: SETUP_READY, verdict: ASLEEP },
	updateZip: { setup: { ...SETUP_READY, folder: { kind: "zip" } }, verdict: ASLEEP },
	updateOwn: { setup: { ...SETUP_READY, folder: { kind: "own" } }, verdict: ASLEEP },
	/** The world works: "Update" asks first. */
	updateAsk: { setup: { ...SETUP_READY, needsSleep: true }, verdict: AWAKE, parts: "works" },
	updating: {
		setup: {
			...SETUP_READY,
			closed: "busy",
			job: job("update", 63.2, 131, { phase: "compile" }, stages(["asleep", "done", 38], ["download", "done", 21], ["replace", "done", 14], ["bots", "running", 58])),
		},
		verdict: UPDATING,
	},
	/** The world works still: it falls asleep only for a version that fits. */
	updateLook: {
		setup: {
			...SETUP_READY,
			closed: "busy",
			job: job("update", 1.4, 4, { phase: "look" }, stages(["look", "running", 4], ["asleep", "waiting", null], ["download", "waiting", null], ["replace", "waiting", null], ["bots", "waiting", null])),
		},
		verdict: UPDATING,
		parts: "works",
	},
	/** The new version has no database in the folder; the world slept before the update. */
	updateNotFit: {
		setup: { ...SETUP_READY, last: { kind: "update", also: [], population: null, result: { kind: "notFit", why: "noLocalDb" }, stages: LOOKED.filter(({ id }) => id !== "asleep"), seconds: 6 } },
		verdict: ASLEEP,
	},
	/** The way to another channel would lead back; with &channels=older its window says so before. */
	switchOlder: {
		setup: { ...SETUP_READY, last: { kind: "update", also: [], population: null, result: { kind: "notFit", why: "older" }, stages: LOOKED.filter(({ id }) => id !== "asleep"), seconds: 6 } },
		verdict: ASLEEP,
	},
	/** A folder of the channel "dev": there are two ways from it. */
	onDev: { setup: { ...SETUP_READY, folder: { ...ON_MAIN, branch: "dev" } }, verdict: ASLEEP },
	/** The new version asks for a newer launcher; with &launcher=newer there is one. */
	updateOldLauncher: {
		setup: { ...SETUP_READY, needsSleep: true, last: { kind: "update", also: [], population: null, result: { kind: "notFit", why: "oldLauncher" }, stages: LOOKED, seconds: 6 } },
		verdict: AWAKE,
		parts: "works",
	},
	/** The files of the folder were put there past the launcher, and they ask for a newer one. */
	folderOldLauncher: { setup: { ...SETUP_READY, closed: "oldLauncher" }, verdict: ASLEEP },
	/** GitHub did not answer, and the world works on. */
	updateNotKnown: {
		setup: { ...SETUP_READY, needsSleep: true, last: { kind: "update", also: [], population: null, result: { kind: "notFit", why: "unknown" }, stages: LOOKED, seconds: 6 } },
		verdict: AWAKE,
		parts: "works",
	},
	updateAsleep: {
		setup: {
			...SETUP_READY,
			closed: "busy",
			job: job("update", 9.1, 22, { phase: "asleep" }, stages(["asleep", "running", 22], ["download", "waiting", null], ["replace", "waiting", null], ["bots", "waiting", null])),
		},
		verdict: UPDATING,
		parts: "works",
	},
	updateDone: {
		setup: { ...SETUP_READY, folder: { ...ON_MAIN, sha: TIP }, last: { kind: "update", also: [], population: null, result: { kind: "done", changed: true }, stages: UPDATED, seconds: 199 } },
		verdict: ASLEEP,
	},
	updateSame: {
		setup: {
			...SETUP_READY,
			last: { kind: "update", also: [], population: null, result: { kind: "done", changed: false }, stages: stages(["download", "done", 9], ["replace", "skipped", null], ["bots", "skipped", null]), seconds: 9 },
		},
		verdict: ASLEEP,
	},
	updateFailed: {
		setup: {
			...SETUP_READY,
			last: {
				kind: "update", also: [], population: null,
				result: {
					kind: "failed",
					stage: "download",
					failure: { kind: "failed", details: "SETUP 23 FAILED: GitHub did not answer (fatal: unable to access the repository: Could not resolve host: github.com). Nothing was changed." },
				},
				stages: stages(["download", "failed", 27], ["replace", "waiting", null], ["bots", "waiting", null]),
				seconds: 27,
			},
		},
		verdict: ASLEEP,
	},
	/** The files are new already, and the bots are of the last version. */
	updateBotsFailed: {
		setup: {
			...SETUP_READY,
			folder: { ...ON_MAIN, sha: TIP },
			install: REBUILD,
			last: {
				kind: "update", also: [], population: null,
				result: { kind: "failed", stage: "bots", failure: { kind: "failed", details: "SETUP 09 FAILED: the bots were not compiled, see setup\\logs\\09_build_bots.log." } },
				stages: stages(["download", "done", 21], ["replace", "done", 14], ["bots", "failed", 47]),
				seconds: 82,
			},
		},
		verdict: { ...ASLEEP, world: "playable", remarks: ["botsStale"] },
	},
	updateNotAsleep: {
		setup: {
			...SETUP_READY,
			needsSleep: true,
			last: {
				kind: "update", also: [], population: null,
				result: { kind: "notAsleep", why: "cancelled" },
				stages: stages(["asleep", "failed", 11], ["download", "waiting", null], ["replace", "waiting", null], ["bots", "waiting", null]),
				seconds: 11,
			},
		},
		verdict: AWAKE,
		parts: "works",
	},
	updateUnfinished: { setup: { ...SETUP_READY, unfinished: true }, verdict: ASLEEP },
	/** The files are of two versions: nothing is built of them. */
	updateUnfinishedRebuild: {
		setup: { ...SETUP_READY, install: { ...REBUILD, closed: "unfinished" }, unfinished: true },
		verdict: { ...ASLEEP, remarks: ["botsStale"] },
	},
	setupClosed: { setup: { ...SETUP_READY, install: REBUILD, closed: "world" }, verdict: { ...AWAKE, remarks: ["botsStale"] }, parts: "works" },
};

/** The works of the demo: a second and a half for a phase. */
const PHASE_SECONDS = 1.5;
const PHASES: Record<StageId, PhaseId[]> = {
	look: ["look"],
	asleep: ["asleep"],
	download: ["fetch"],
	replace: ["snapshot", "check"],
	core: ["checks", "java", "ant", "mobius", "build"],
	database: ["dbDownload", "dbUnpack", "dbMake"],
	schema: ["unpackServer", "dbRoot", "dbImport"],
	bots: ["sources", "hooks", "compile", "deploy", "rules"],
	geodata: ["geodata"],
	geodataGet: ["checks", "geoDownload", "geoUnpack", "geoInstall"],
	aside: ["checks", "stopDatabase", "dataAside", "botsAside", "checkCopy"],
	newDatabase: ["checks", "dbMake"],
	swap: ["checks", "stopDatabase", "worldAside", "putBack", "checkWorld"],
	seal: ["checks", "lastCopy"],
	coreFresh: ["checks", "mobius", "build"],
	llm: ["llmCard", "llmEngine", "llmLibraries", "llmModel", "llmTest"],
	client: ["checks", "clientDownload", "clientUnpack", "clientPlace", "clientFiles"],
	voice: ["checks", "voiceEngine", "voiceSpeech", "voiceVoices"],
	population: ["population"],
};

const SIZES: Partial<Record<PhaseId, number>> = { dbDownload: 102 * MB, llmModel: 2_497_280_256, geoDownload: 278_218_177, clientDownload: 3_949_922_537, voiceEngine: 520 * MB };
const NOTHING = which(() => false);
/** These cannot be broken off without harm. */
const HOLDS: PhaseId[] = ["llmCard", "llmTest", "clientPlace", "clientFiles"];

const PORTS_REST = {
	gameServer: { activity: "stopped", port: 7777, occupiedBy: null },
	loginServer: { activity: "stopped", port: 2106, occupiedBy: null },
} as const;

/** The server after its last stage. */
function serverDone(kind: JobKind, before: ProjectState, setup: Setup): ProjectState {
	const { clientReady, partsTotal } = before.verdict;
	const verdict: Partial<Verdict> = clientReady ? { ...ASLEEP, world: "ready", remarks: [] } : INSTALLED_WITHOUT_GAME;
	return {
		...before,
		projectVersion: kind === "update" ? "2026.12.26.2" : before.projectVersion,
		verdict: { ...before.verdict, ready: true, blocking: [], partsReady: partsTotal, ...verdict },
		running: { ...before.running, ...PORTS_REST },
		setup: {
			...setup,
			install: { ...IN_PLACE, geodata: setup.install.geodata === "zip" || setup.install.geodata === "download" ? null : setup.install.geodata, llm: setup.install.llm, client: setup.install.client, voice: setup.install.voice },
			repair: REPAIRS,
			folder: kind === "update" ? UPDATED_FOLDER : setup.folder,
			needsSleep: false,
			unfinished: false,
		},
	};
}

/** The bot AI model in its place. */
function withModel(state: ProjectState): ProjectState {
	const { verdict, running, setup } = state;
	const remarks = verdict.remarks.filter((remark) => remark !== "llm");
	return {
		...state,
		verdict: { ...verdict, remarks, world: verdict.world === "playable" && remarks.length === 0 ? "ready" : verdict.world },
		running: { ...running, chatModel: { ...running.chatModel, installed: true } },
		llm: { installed: true, on: state.llm?.on ?? true, locked: null },
		setup: setup && { ...setup, install: { ...setup.install, llm: null } },
	};
}

/** The game in its place. */
function withGame(state: ProjectState): ProjectState {
	const { verdict, setup, client } = state;
	const clientReady = client?.entry.kind === "open";
	const world = verdict.world === "playable" && clientReady && verdict.remarks.length === 0 ? "ready" : verdict.world;
	return {
		...state,
		verdict: { ...verdict, clientReady, world, action: verdict.world === "running" && clientReady ? "play" : verdict.action },
		client: client && { entry: client.entry, free: client.free, locked: null, work: null, failure: null, place: "here", fixes: [{ id: "temple", put: true }, { id: "board", put: true }, { id: "chat", put: true }] },
		setup: setup && { ...setup, install: { ...setup.install, client: null } },
	};
}

/** The voice in its place. */
function withVoice(state: ProjectState): ProjectState {
	const { setup, voice } = state;
	return { ...state, voice: voice && { ...voice, engines: "ready", locked: null }, setup: setup && { ...setup, install: { ...setup.install, voice: null } } };
}

/** The same after a button of "Repair". */
export function demoRepair(work: RepairWork, before: ProjectState): () => ProjectState {
	const repair = before.setup?.repair ?? REPAIRS;
	const kind: RepairKind = work === "rebuildFresh" ? "rebuild" : work;
	return demoWork(kind, false, NOTHING, before, repair[work]?.stages ?? []);
}

/** What the core says after "Install" or "Update" was pressed in the state `before`, by the clock; `repairs` - the stages of a repair. */
export function demoWork(kind: JobKind, sleeps: boolean, takes: Which, before: ProjectState, repairs: StageId[] = [], bots: Waves | null = null): () => ProjectState {
	const from = Date.now();
	const setup = before.setup ?? SETUP_READY;
	const besides: StageId[] = [...(kind === "llm" || takes.llm ? (["llm"] as const) : []), ...(kind === "client" || takes.client ? (["client"] as const) : []), ...(kind === "voice" || takes.voice ? (["voice"] as const) : [])];
	const alone = kind === "llm" || kind === "client" || kind === "voice";
	const server: StageId[] = isRepair(kind) ? repairs : kind === "update" ? ["look", ...(sleeps ? (["asleep"] as const) : []), "download", "replace", "bots"] : alone ? [] : [...(sleeps ? (["asleep"] as const) : []), ...setup.install.stages, ...(bots ? (["population"] as const) : [])];
	const works = [...server, ...besides];
	const course = works.flatMap((stage) => PHASES[stage].map((phase) => ({ stage, phase })));
	const secondsOf = (stage: StageId) => PHASES[stage].length * PHASE_SECONDS;
	const base = { ...before, sleep: before.sleep && { ...before.sleep, canSleep: false, canRestart: false } };
	const done = alone ? before : serverDone(kind, base, setup);
	const ready: ProjectState = alone || !done.population ? done : { ...done, population: { ...done.population, locked: null, ...(bots && { state: { kind: "ordered", order: bots, goes: false } }) } };
	const all = course.length * PHASE_SECONDS;
	return () => {
		const model = besides.includes("llm");
		const seconds = (Date.now() - from) / 1000;
		const step = course[Math.floor(seconds / PHASE_SECONDS)];
		if (!step) {
			const last: JobEnd = {
				kind,
				result: { kind: "done", changed: !alone },
				also: [], population: null,
				stages: stages(...works.map((id): [StageId, "done", number] => [id, "done", secondsOf(id)])),
				seconds: all,
			};
			const half = model ? withModel(ready) : ready;
			const most = besides.includes("client") ? withGame(half) : half;
			const end = besides.includes("voice") ? withVoice(most) : most;
			return { ...end, setup: end.setup && { ...end.setup, last } };
		}
		const current = works.indexOf(step.stage);
		const passed = (index: number) => works.slice(0, index).reduce((sum, stage) => sum + secondsOf(stage), 0);
		const background = isAside(step.stage);
		const size = SIZES[step.phase] ?? null;
		const part = (seconds % PHASE_SECONDS) / PHASE_SECONDS;
		const work: Job = {
			kind,
			background,
			percent: (seconds / all) * 100,
			asidePercent: background ? ((seconds - passed(current)) / secondsOf(step.stage)) * 100 : null,
			seconds,
			now: { phase: step.phase, bytes: size && size * part, total: size, slow: false },
			stages: works.map((id, index) => ({
				id,
				state: index < current ? "done" : index === current ? "running" : "waiting",
				seconds: index < current ? secondsOf(id) : index === current ? seconds - passed(index) : null,
			})),
			canStop: background && !HOLDS.includes(step.phase),
			stopping: false,
			stopFailed: null,
		};
		const now: ProjectState = background
			? besides.slice(0, besides.indexOf(step.stage)).reduce((state, done) => (done === "llm" ? withModel(state) : withGame(state)), ready)
			: { ...base, verdict: { ...before.verdict, world: isRepair(kind) ? "repairing" : kind === "install" ? "installing" : "updating", tone: "quiet", action: null } };
		return { ...now, setup: { ...(now.setup ?? setup), last: null, closed: "busy", job: work } };
	};
}

const KINDS = ["latest", "newer", "noGit", "noAnswer", "noBranch", "closed"] as const satisfies UpdateAnswer["kind"][];
const LATEST = ["updateLatest", "updateDone", "updateSame", "updateUnfinished", "updateUnfinishedRebuild", "updateBotsFailed"];

const ARCHIVE: Record<string, [main: string | null, stage: string | null]> = {
	newer: ["2026.12.24", "2026.12.29.2"],
	latest: ["2026.12.09", "2026.12.10.5"],
	older: ["2026.12.09", "2026.12.10.2"],
	noBranch: [null, "2026.12.29.2"],
	unknown: [null, null],
};

/** The numbers of the channels against 2026.12.10.5 of the demo. */
export function ofArchive(asked: string | null): UpdateAnswer {
	const nothing = { branch: null, sha: null, tip: null, count: null, versions: null, details: null };
	switch (asked) {
		case "noAnswer":
			return { ...nothing, kind: asked, details: "curl: (6) Could not resolve host: api.github.com" };
		case "refused":
			return { ...nothing, kind: asked, details: "HTTP 403" };
		case "noCurl":
		case "closed":
			return { ...nothing, kind: asked };
		default: {
			const [main, stage] = ARCHIVE[asked ?? ""] ?? ARCHIVE.newer!;
			return { ...nothing, kind: "versions", versions: { main, stage } };
		}
	}
}

/** What GitHub answers in this demo. */
export function demoGitHub(asked: URLSearchParams): (state: ProjectState) => UpdateAnswer {
	// The answer of another demo must not be taken for one of this.
	localStorage.removeItem("l2sp.update");
	localStorage.removeItem("l2sp.updateTried");
	localStorage.removeItem("l2sp.updateTriedArchive");
	const kind = KINDS.find((one) => one === asked.get("update")) ?? (LATEST.includes(asked.get("demo") ?? "") ? "latest" : "newer");
	return ({ setup }) => {
		const folder = setup?.folder;
		if (folder?.kind === "zip") {
			return ofArchive(asked.get("update"));
		}
		if (folder?.kind !== "git") {
			return { kind: "closed", branch: null, sha: null, tip: null, count: null, versions: null, details: null };
		}
		const { branch, sha } = folder;
		const silent = kind === "noGit" || kind === "noAnswer" || kind === "closed";
		const latest = kind === "latest" || sha === TIP;
		return {
			kind: silent || kind === "noBranch" ? kind : latest ? "latest" : "newer",
			branch,
			sha,
			tip: silent || kind === "noBranch" ? null : latest ? sha : TIP,
			count: kind === "newer" && !latest ? 14 : null,
			versions: null,
			details: kind === "noAnswer" ? "fatal: unable to access the repository: Could not resolve host: github.com" : null,
		};
	};
}

const LAUNCHERS = ["latest", "newer", "trial", "noPage", "noCurl", "noAnswer", "refused"] as const;

/** &launcher=newer brings the window about a new launcher, "trial" - about a trial version, which only the channel "stage" is told of, "noPage" - the
 * one whose page does not open; the rest is what the settings say. */
export function demoLauncher(asked: URLSearchParams): Pick<Core, "checkLauncher" | "openLauncherPage"> & { ofTrials: (state: ProjectState) => ProjectState } {
	for (const key of ["l2sp.launcher", "l2sp.launcherTried", "l2sp.launcherSkipped"]) {
		localStorage.removeItem(key);
	}
	const kind = LAUNCHERS.find((one) => one === asked.get("launcher")) ?? "latest";
	const silent = kind === "noCurl" || kind === "noAnswer" || kind === "refused";
	const details = { noCurl: null, noAnswer: "curl: (6) Could not resolve host: api.github.com", refused: "HTTP 403" };
	return {
		checkLauncher: async () => {
			await new Promise((done) => setTimeout(done, 1200));
			return silent
				? { kind, release: null, trial: null, details: details[kind] }
				: { kind: "answered", release: kind === "newer" || kind === "noPage" ? "0.2.0" : null, trial: kind === "trial" ? "0.2.0-beta.1" : null, details: null };
		},
		openLauncherPage: async () => {
			if (kind === "noPage") {
				throw new Error("os error 1155");
			}
		},
		ofTrials: (state) =>
			kind === "trial" && state.setup?.folder.kind === "git" ? { ...state, setup: { ...state.setup, folder: { ...state.setup.folder, branch: "stage" } } } : state,
	};
}

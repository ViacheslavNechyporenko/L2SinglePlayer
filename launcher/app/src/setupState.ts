// What the core says of the setup: the works on the project and on the server, their plan, course and end. A part of the answer of the
// core (src-tauri\src\setup*.rs, repair*.rs); project.ts gives these types on.
import type { ClientOffer } from "./client";
import type { Waves } from "./population";
import type { VoiceOffer } from "./voice";

/** A step of the setup did not go well (src-tauri\src\hidden_step.rs). */
export interface StepFailure {
	/**
	 * noStep - the project folder has no file of the step, `details` is its path; wizardDatabase - the database of this folder was set up
	 * by the wizard, and only the wizard can finish it; gameOpen - the game of this folder is open; strangePath - Windows cannot say the
	 * name of the folder the player has shown.
	 */
	kind: "notStarted" | "timedOut" | "failed" | "busy" | "closed" | "noStep" | "wizardDatabase" | "gameOpen" | "strangePath";
	details: string | null;
}

/** The stages of a work, in the words of the page. */
export type StageId =
	| "look"
	| "asleep"
	| "download"
	| "replace"
	| "core"
	| "database"
	| "schema"
	| "bots"
	| "geodata"
	/** The geodata from the network; "geodata" - from the archive of the player. */
	| "geodataGet"
	| "llm"
	/** The game itself. */
	| "client"
	/** The programs of the voice of the companions. */
	| "voice"
	/** The order of the bots that settle the world. */
	| "population"
	| "aside"
	| "newDatabase"
	| "swap"
	| "seal"
	| "coreFresh";
/** What a stage does now. */
export type PhaseId =
	| "look"
	| "asleep"
	| "checks"
	| "git"
	| "java"
	| "ant"
	| "mobius"
	| "build"
	| "dbDownload"
	| "dbUnpack"
	| "dbMake"
	| "unpackServer"
	| "dbRoot"
	| "dbImport"
	| "sources"
	| "hooks"
	| "compile"
	| "deploy"
	| "rules"
	| "geodata"
	| "fetch"
	| "snapshot"
	| "check"
	| "llmCard"
	| "llmEngine"
	| "llmLibraries"
	| "llmModel"
	| "llmTest"
	| "geoDownload"
	| "geoUnpack"
	| "geoInstall"
	| "clientDownload"
	| "clientUnpack"
	| "clientPlace"
	| "clientFiles"
	| "voiceEngine"
	| "voiceSpeech"
	| "voiceVoices"
	| "population"
	| "stopDatabase"
	| "dataAside"
	| "botsAside"
	| "checkCopy"
	| "worldAside"
	| "putBack"
	| "checkWorld"
	| "lastCopy";
/** The works of "Repair" on the page "Diagnostics". */
export type RepairKind = "access" | "reset" | "return" | "rebuild";
/** llm - the bot AI model without the server, with the game and the voice after it if they were left; client - the game, with the voice after
 * it if that was left; voice - only the voice. */
export type JobKind = "install" | "update" | "llm" | "client" | "voice" | RepairKind;

export interface StageView {
	id: StageId;
	state: "waiting" | "running" | "done" | "skipped" | "failed";
	seconds: number | null;
}

export interface Job {
	kind: JobKind;
	/** The server is not touched any more: only the bot AI model, the game or the voice is being set up, and the world lives on beside it. */
	background: boolean;
	/** 0-100, by the usual time of the stages; it never goes back. */
	percent: number;
	/** The same of the stage of now alone, the model, the game or the voice; null - it is not in the background yet. */
	asidePercent: number | null;
	stages: StageView[];
	/** bytes, total - of a download; total null - the size is not known. slow - much longer than usual. */
	now: { phase: PhaseId; bytes: number | null; total: number | null; slow: boolean };
	/** Seconds since its start. */
	seconds: number;
	/** What comes beside the world can be broken off now without harm: it is downloaded or unpacked. */
	canStop: boolean;
	/** It was told to stop, and its programs have not gone yet. */
	stopping: boolean;
	/** It was told to stop and did not: the download goes on. */
	stopFailed: StepFailure | null;
}

export interface JobEnd {
	kind: JobKind;
	result:
		/** changed - an update brought another version; an installation is always true. */
		| { kind: "done"; changed: boolean }
		| { kind: "failed"; stage: StageId; failure: StepFailure }
		/** It ended without a launcher and is not done; stage - the first one that is left. */
		| { kind: "broken"; stage: StageId }
		/** The player has stopped the download; stage - the first one that is left. Not an error: what is downloaded stays. */
		| { kind: "stopped"; stage: StageId }
		/** The world did not fall asleep with everything saved for sure: the work was not begun. */
		| { kind: "notAsleep"; why: "unknown" | "forced" | "left" | "cancelled" | "refused" }
		/** The new version does not fit this folder, or it could not be found out: nothing was changed, and the world was not touched. */
		| { kind: "notFit"; why: "noLocalDb" | "oldLauncher" | "older" | "unknown" };
	/** The model, the game and the voice do not wait for the good end of each other: what else did not come out beside `result`. */
	also: { stage: StageId; failure: StepFailure }[];
	stages: StageView[];
	seconds: number;
	/** The bots ordered with an installation that has not come to them: "Continue" orders the same ones. */
	population: Waves | null;
}

/** The bot AI model as it would be set up on this computer (src-tauri\src\setup_plan.rs). */
export interface LlmOffer {
	/** The name of the video card; null - there is none, or Windows did not say. */
	card: string | null;
	/** Bytes of its own memory. */
	memory: number | null;
	build: "cuda" | "vulkan" | "cpu";
	/** Why it would work on the processor; null - on the card. */
	weak: "noCard" | "memory" | "unknown" | null;
	/** Of the download. */
	bytes: number;
	/** What has to be free on the disk before it. */
	needed: number;
	/** About how long it takes. */
	seconds: number;
}

/** The switch of the bot AI model (src-tauri\src\llm_switch.rs). It counts from the next start of the world. */
export interface LlmSwitch {
	installed: boolean;
	on: boolean;
	/** updating - a work of the launcher goes on; llmElsewhere - step 08 of somebody else does. */
	locked: "noStep" | "updating" | "llmElsewhere" | null;
}

export interface InstallPlan {
	/** What the server lacks, in the order of the work; empty - everything is in place. */
	stages: StageId[];
	/** About how long they take. */
	seconds: number;
	/** What has to be free on the disk before them. */
	needed: number;
	/** What the geodata would come from; null - it is on the server. "zip" of geodata_src and "download" are stages of the launcher. */
	geodata: "zip" | "download" | "l2d" | "packed" | "none" | null;
	/**
	 * A stage of the plan cannot be done in this folder: its path does not suit the build, a step of it is not there, or the last update
	 * broke off and the files are of two versions (unfinished). Neither the update nor the model is hindered by it. halfWorld - a work of
	 * "Repair" has to be done to its end first, before an update too; noData - the files of the database are gone from their folder.
	 */
	closed: "path" | "noStep" | "unfinished" | "halfWorld" | "noData" | null;
	/** null - it is installed, or this version of the project cannot set it up from here. */
	llm: LlmOffer | null;
	/** The game; null - it is here, a link leads to the one of the player, or this version of the project cannot download it. */
	client: ClientOffer | null;
	/** The voice; null - it is here, or this version of the project cannot download it from here. */
	voice: VoiceOffer | null;
}

/** What a button of "Repair" begins; rebuildFresh - with the source files of the server downloaded anew. */
export type RepairWork = RepairKind | "rebuildFresh";

/** One work of "Repair" in this folder (src-tauri\src\repair_plan.rs). */
export interface RepairOffer {
	stages: StageId[];
	/** About how long they take. */
	seconds: number;
	/** What does not pass by itself; what closes every work is in Setup.closed. */
	closed:
		| "unfinished"
		| "strange"
		| "halfWorld"
		| "notInstalled"
		/** The database is a service of Windows. */
		| "system"
		| "noData"
		| "accessFirst"
		| "copyBroken"
		/** The database of that world was itself not filled to the end; its files lie in Repairs.copyFolder. */
		| "copyHalf"
		| "copyMariadb"
		| "copyCore"
		| "copyNewer"
		| "path"
		| "noStep"
		| null;
}

export interface WorldCopy {
	/** Unix time in milliseconds; null, as the other two - it is not known. */
	time: number | null;
	bytes: number | null;
	/** Of the project then. */
	version: string | null;
}

export interface Repairs {
	access: RepairOffer;
	/** With `pending` - what is left of it; the same of the next one. */
	reset: RepairOffer;
	/** null - there is no copy of a world. */
	return: RepairOffer | null;
	rebuild: RepairOffer;
	rebuildFresh: RepairOffer;
	/** The last build of the bots did not come out. */
	buildFailed: boolean;
	copy: WorldCopy | null;
	/** Where the files of that world lie, from the folder of the game; null - there is no copy. */
	copyFolder: string | null;
	/** The database of now was not filled to the end: set aside, it could not be brought back. */
	nowHalf: boolean;
	/** After this work the world of the copy could not come back: the server becomes another version. */
	rebuildLosesCopy: boolean;
	freshLosesCopy: boolean;
	/** The work on the world that is not done to its end; strange - its mark cannot be read. */
	pending: "reset" | "return" | "strange" | null;
}

/** Where the project folder came from. */
export type Folder =
	/** channel - main, stage or dev: the launcher updates only these. */
	| { kind: "git"; branch: string; sha: string; channel: boolean }
	| { kind: "zip" }
	/** A copy of a developer, or its .git cannot be read. */
	| { kind: "own" };

/** Setting up and updating (the page "Setup"). */
export interface Setup {
	/** Goes on now. */
	job: Job | null;
	/** How the last work of this run of the launcher ended. */
	last: JobEnd | null;
	install: InstallPlan;
	repair: Repairs;
	folder: Folder;
	/** The last update broke off: the next one puts the files back first. */
	unfinished: boolean;
	/** The world works and can be put to sleep from here: the player is asked before the work. */
	needsSleep: boolean;
	/** Why no work can be begun. The model, the game and the voice do not wait for the world; llmElsewhere, clientElsewhere,
	 * voiceElsewhere - step 08, 37 or 25 works and is not of this launcher; ownFolder - this launcher works with the folder of the player (ClientView.work);
	 * oldLauncher - the project asks for a newer launcher (launcher_contract.rs). */
	closed: "world" | "unknown" | "busy" | "llmElsewhere" | "clientElsewhere" | "voiceElsewhere" | "ownFolder" | "oldLauncher" | null;
}

/** What GitHub says of the channel of the folder. */
export interface UpdateAnswer {
	kind: "latest" | "newer" | "noGit" | "noAnswer" | "noBranch" | "versions" | "noCurl" | "refused" | "closed";
	branch: string | null;
	sha: string | null;
	tip: string | null;
	/** Changes in the new version; null - not known before the download. */
	count: number | null;
	/** The numbers of the channels: for a folder from an archive, and before one goes to another channel; null in it - this channel has none. */
	versions: { main: string | null; stage: string | null } | null;
	details: string | null;
}

/** What GitHub said of the releases of the launcher (src-tauri\src\launcher_release.rs): the latest number of each kind. noCurl - nothing to
 * ask with; refused - an answer without the list. */
export interface LauncherAnswer {
	kind: "answered" | "noCurl" | "noAnswer" | "refused";
	release: string | null;
	trial: string | null;
	details: string | null;
}

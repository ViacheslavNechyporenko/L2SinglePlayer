// Event and state types shared with the launcher core (src-tauri/src/events.rs, launcher_core.rs, experiments.rs).
// Event format: launcher plan, section 6.3. One JSON object per line, prefixed with EVENT_LINE_PREFIX,
// ASCII only: human text is never sent, only a dictionary key and its arguments.

export const EVENT_FORMAT_VERSION = 1;
export const EVENT_LINE_PREFIX = "@@L2EV ";
export const SNAPSHOT_VERSION = 2;

/** Stable error codes (plan 6.3). */
export type ErrorCode =
	| "NO_GIT"
	| "BAD_PATH"
	| "DB_NOT_FOUND"
	| "ROOT_LOGIN_FAILED"
	| "SERVER_RUNNING"
	| "HOOK_ANCHOR"
	| "BUILD_FAILED"
	| "DOWNLOAD_FAILED"
	| "NO_SOURCE"
	| "CHECKSUM_MISMATCH"
	| "NEED_ADMIN"
	| "PORT_BUSY"
	| "NO_DISK_SPACE"
	| "GAME_RUNNING"
	| "CANCELLED";

/** Final state of a run, carried only by the `result` event. */
export type ResultState = "done" | "failed" | "cancelled";

export type LogLevel = "debug" | "info" | "warn" | "error";

/** Arguments of a dictionary message (the core also sends nested values, e.g. a stop reply). */
export type EventArgs = Record<string, unknown>;

interface EventBase {
	/** Format version. */
	v: number;
	/** Timestamp, ISO 8601 with offset (the design contract calls it `timestamp`). */
	ts: string;
	/** Set by the launcher (environment variable L2SP_OPERATION_ID). */
	operationId: string;
	/** For setup steps: `step.NN`. */
	componentId: string;
	messageKey?: string;
	args?: EventArgs;
}

export interface PhaseEvent extends EventBase {
	type: "phase";
	phase: number;
	phases: number;
}

/**
 * Determinate progress. The design contract's `progressNullable` is this event or its absence:
 * no progress event means indeterminate progress.
 */
export interface ProgressEvent extends EventBase {
	type: "progress";
	done: number;
	total: number;
	unit: string;
}

export interface LogEvent extends EventBase {
	type: "log";
	level: LogLevel;
}

/** The user has to act. */
export interface NeedEvent extends EventBase {
	type: "need";
}

/** Exactly one per run. */
export interface ResultEvent extends EventBase {
	type: "result";
	state: ResultState;
	errorCode?: ErrorCode;
}

export type LauncherEvent = PhaseEvent | ProgressEvent | LogEvent | NeedEvent | ResultEvent;

/** Verdict of the "is this our process" check (plan 4.3). */
export type Ownership = "owned" | "unmanaged" | "foreign" | "stale" | "gone";

/** Who dies with the launcher (plan 4.2, 4.4). */
export type JobMode = "kill_on_close" | "none";

export type Encoding = "utf8" | "oem";

/** A row of the process table (launcher_core.rs ProcessView). */
export interface ProcessEntry {
	id: number;
	component: string;
	label: string;
	pid: number;
	image: string;
	job: JobMode;
	ownership: Ownership;
	/** starting · running · ready · stopping · saving · exited · killed */
	state: string;
	/** ISO 8601. */
	startedAt: string;
	exitCode: number | null;
	stdoutLines: number;
	stderrLines: number;
	canStop: boolean;
	/** E5: "the stop takes too long: wait or force?" is open. */
	stopQuestion: boolean;
	/** Server only, after the exit: the save marker was there. */
	saved: boolean | null;
	/** Dictionary key of an explanation (e.g. why there is no stop button). */
	note: string | null;
	port: number | null;
	encoding: Encoding;
	/** Last output lines, "out| …" / "err| …". */
	tail: string[];
}

export interface WindowSample {
	event: "create" | "show";
	pid: number;
	class: string;
	visible: boolean;
	inTree: boolean;
}

/** Window detector counters (watch/windows.rs). */
export interface WindowStats {
	createdInTree: number;
	showEventsInTree: number;
	shownInTree: number;
	consoleInTree: number;
	consoleAny: number;
	vanished: number;
	samples: WindowSample[];
}

export interface E1Kind {
	kind: string;
	command: string;
	runs: number;
	ok: number;
	failed: number;
	totalMs: number;
	lastError: string | null;
}

export interface E1Report {
	running: boolean;
	runsPerKind: number;
	done: number;
	total: number;
	fakeServerGui: boolean;
	startedAt: string;
	finishedAt: string | null;
	kinds: E1Kind[];
	windows: WindowStats;
	error: string | null;
}

export interface Check {
	name: string;
	expected: string;
	actual: string;
	ok: boolean;
}

export interface E2Report {
	running: boolean;
	oemCodepage: number;
	checks: Check[];
	finishedAt: string | null;
}

export type ServerJobPlan = "plain" | "breakaway" | "silent_breakaway" | "inherits";

/** E6: the Job the launcher itself runs in, and how the server is started. */
export interface JobInfo {
	launcherInJob: boolean | null;
	outerLimitFlags: number | null;
	serverPlan: ServerJobPlan | null;
	expendableJob: boolean;
	error: string | null;
}

export type WindowMode = "visible" | "hidden" | "destroyed";

/** Whole UI state, always taken from the core (command `snapshot`), never kept by the page alone. */
export interface Snapshot {
	v: number;
	takenAtUnixMs: number;
	root: string;
	proto: string;
	launcherPid: number;
	processes: ProcessEntry[];
	events: LauncherEvent[];
	e1: E1Report | null;
	e2: E2Report | null;
	job: JobInfo;
	windowsNow: WindowStats;
	watchError: string | null;
	quitting: boolean;
	windowMode: WindowMode;
	worldRunning: boolean;
	oemCodepage: number;
}

/** Arguments of the start commands (launch.rs). */
export interface EchoOptions {
	lines: number;
	child: boolean;
	hang: boolean;
}

export interface FakeServerOptions {
	gui: boolean;
	hangSave: boolean;
	/** Pause of the fake save, ms (the real server: 5000). */
	saveMs: number;
}

export interface StepOptions {
	phases: number;
	askInput: boolean;
	exitCode: number;
	fail: boolean;
	cyrillic: boolean;
}

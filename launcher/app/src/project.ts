// The answer of the core (src-tauri\src\project.rs), the hook that asks for it, and what the buttons ask of it.
import { invoke, isTauri } from "@tauri-apps/api/core";
import { useCallback, useEffect, useRef, useState } from "react";
import type { AdminView } from "./admins";
import type { SettingsCore } from "./authorSettings";
import { changesClient, changesRates, getsAside, saysItself, startsJob } from "./button";
import type { ClientView } from "./client";
import { failureAfter } from "./localDatabase";
import { argsOf, type PopulationView, type Waves } from "./population";
import type { RateValues } from "./rates";
import { Answers, mayLook, pauseAfter, Rechecker } from "./schedule";
import type { LauncherAnswer, LlmSwitch, RepairWork, Setup, StepFailure, UpdateAnswer } from "./setupState";
import { keepsFailure } from "./stopping";
import type { VoiceView } from "./voice";

export type * from "./setupState";

/** installing - a step of the setup writes its log now: how it ends is not known yet. */
export type Condition = "ok" | "attention" | "missing" | "installing";
export type ComponentId = "core" | "database" | "geodata" | "bots" | "llm" | "voice" | "client";
export type WizardStep = "build" | "db" | "geo" | "bots" | "llm" | "voice" | "client";
export type Activity = "running" | "starting" | "stopping" | "stopped" | "occupied" | "silent" | "unknown";

export interface Message {
	key: string;
	args: Record<string, unknown>;
}

/** localAi - "Intelligence", the tab of the models on this computer; repair - the block "Repair" of the page itself; client - the launcher
 * gets the game (client.ts); setup - "Install" on the page "Setup". */
export type Fix = { kind: "wizard"; step: WizardStep } | { kind: "file"; file: string } | { kind: "localAi" | "repair" | "client" | "setup" };

export interface Component {
	id: ComponentId;
	state: Condition;
	launchPart: boolean;
	blocksLaunch: boolean;
	optional: boolean;
	remark: string | null;
	messages: Message[];
	fix: Fix;
}

export interface PortService {
	activity: Activity;
	port: number;
	occupiedBy: string | null;
}

export interface ModelService extends PortService {
	installed: boolean;
	/** start_llm.bat will not start it and it is not seen at work: the player switched it off, or the 8B one is not asked for. Decided by the core. */
	switchedOff: boolean;
}

export interface DatabaseService {
	activity: Activity;
	processes: string[];
	ports: number[] | null;
	/** The game folder has a database of its own: then `activity` is about it alone, and the two lists above are empty. */
	local: LocalDatabase | null;
}

/** The database of the game folder (src-tauri\src\local_db.rs). */
export interface LocalDatabase {
	/** null - its settings name none. */
	port: number | null;
	/** "occupied" - the program on that port. */
	occupiedBy: string | null;
	/** It is made to the end and lies in its place, so it starts together with the world. */
	ready: boolean;
	/** It stayed at work without the world, and it may be stopped. */
	stuck: boolean;
}

export type World =
	| "noRoot"
	/** The world works without the database of its folder: what is played now will not be saved. */
	| "databaseLost"
	| "running"
	| "loginStopped"
	| "starting"
	| "stopping"
	/** The world falls asleep and wakes again by itself. */
	| "restarting"
	| "occupied"
	| "unknown"
	| "gameStopped"
	/** The launcher sets up the server. */
	| "installing"
	/** The launcher does a work of "Repair". */
	| "repairing"
	/** Such a work has moved the world and has not come to its end: there is no whole world in the folder. */
	| "halfWorld"
	/** The launcher updates the project, or a step of the setup works in a window of its own. */
	| "updating"
	| "databaseBusy"
	| "blocked"
	| "noStartFile"
	/** Another program holds the port of the database of the folder. */
	| "databaseOccupied"
	| "databaseStopped"
	| "databaseUnknown"
	| "playable"
	| "ready";

/** install - only the way to the page "Setup": the button there starts it. */
export type Action = "wake" | "play" | "install";

/** Decided by the core (src-tauri\src\verdict.rs); the page only finds the words. */
export interface Verdict {
	world: World;
	tone: "ok" | "quiet" | "attention" | "error";
	/** What the button does; null - it is locked. */
	action: Action | null;
	/** The launcher started the world, and it did not come up. */
	wakeFailed: boolean;
	/** Everything the world needs to start is installed. */
	ready: boolean;
	/** The game itself is ready; only "Play" asks for it. */
	clientReady: boolean;
	blocking: ComponentId[];
	remarks: string[];
	partsReady: number;
	partsTotal: number;
	occupied: PortService | null;
	missingFiles: string[];
}

/** In bytes (src-tauri\src\memory.rs). */
export interface WorldMemory {
	need: number;
	free: number;
	total: number;
	short: boolean;
}

/** Asked instead of the start: the memory may be not enough. */
export interface MemoryQuestion extends WorldMemory {
	programs: { name: string; bytes: number }[];
}

export interface Variant {
	gb: number;
	bots: number;
	available: boolean;
	advised: boolean;
}

/** src-tauri\src\server_memory.rs */
export interface ServerMemory {
	limit: { kind: "set"; bytes: number } | { kind: "absent" } | { kind: "unknown" };
	total: number | null;
	variants: Variant[];
	canUndo: boolean;
	outOfMemory: boolean;
	locked: "noStep" | "world" | "occupied" | "unknown" | "updating" | "noSetting" | null;
}

/** The slots of the bot AI model (src-tauri\src\llm_slots.rs). */
export interface LlmSlots {
	/** What llm\slots_4b.txt says; no file is two slots. "own" - something else than 1 or 2, as it is. */
	setting: { kind: "slots"; slots: number } | { kind: "own"; text: string } | { kind: "unknown" };
	/** The slots of the model at work now; null - it does not work, or its log does not say. */
	running: number | null;
	/** At its last start the video memory was not enough. */
	outOfMemory: boolean;
	/** With outOfMemory: the slots of that start, if known (its log says them, or the file has not changed since); null - unknown. */
	failedWith: number | null;
	/** With outOfMemory: the file was changed after that start - its number has not been tried yet. */
	changedSince: boolean;
	/** The model at work has another number than the file: the file works from its next start. */
	differs: boolean;
	locked: "noStep" | "updating" | null;
}

/** The rates of the world as Rates.ini has them (src-tauri\src\server_rates.rs). */
export interface ServerRates {
	values: RateValues;
	/** There are rates from before the first change to go back to. */
	canUndo: boolean;
	locked: "noStep" | "noFile" | "updating" | null;
}

/** The pages of the game server in a browser (src-tauri\src\pages.rs). */
export interface Pages {
	state: "open" | "asleep" | "waking" | "off" | "neverStarted" | "occupied" | "silent" | "unknown";
	port: number | null;
	occupiedBy: string | null;
}

/** Each opens by its name only (Page there). */
export type PageName = "map" | "ai" | "settings" | "crystals" | "gmShop" | "buffer" | "textbook" | "rank" | "quests" | "dungeonLab" | "raidLab";

export interface ReportState {
	state: "ready" | "noLogs" | "noStep";
	/** There is a folder of logs to open. */
	logs: boolean;
}

/** How the last sleep or restart of the world ended. */
export type SleepOutcome =
	| {
			kind: "asleep";
			/** unknown - the server has gone, and its log does not say that it saved; forced - it was ended by force. */
			saved: "yes" | "unknown" | "forced";
			/** Programs of this folder that did not close. */
			left: string[];
			/** It could not be found out whether they are of this folder: they were not touched. */
			unread: string[];
	  }
	| { kind: "restarted" | "cancelled" | "notStarted" | "restartGoes" | "stopGoes" | "wokeAgain" | "restartFailed" };

/** Why nothing was begun or cancelled; "server" - its own words. */
export type SleepRefusal = { kind: "server"; text: string } | { kind: "noAnswer" | "closed" | "underway" };

/** The game server does not end (or, for a restart, does not come): the player decides. */
export interface SleepQuestion {
	why: "slow" | "slowStart" | "broken";
	/** It was told to end by force and is still there. */
	forceFailed: boolean;
}

/** Putting the world to sleep and restarting it (src-tauri\src\sleep_view.rs). */
export interface Sleep {
	stage: "idle" | "countdown" | "cancelling" | "saving" | "broken" | "loading" | "forcing" | "rest";
	kind: "stop" | "restart" | null;
	/** console - a launcher, also before it was opened again; other - the window of the server or a GM. */
	by: "console" | "other" | null;
	/** Seconds. */
	left: number | null;
	/** The launcher follows it to the end; false - it is only shown. */
	busy: boolean;
	/** The launcher closes itself when the world sleeps. */
	closing: boolean;
	/** The game server closed without the launcher, and the launcher closes the rest: at the stage "rest" and in the outcome after it. */
	noticed: boolean;
	canSleep: boolean;
	canRestart: boolean;
	canCancel: boolean;
	/** Why there are no buttons though a game server answers. */
	closed: { kind: "notServed" | "noAnswer" } | { kind: "blind"; why: string | null } | { kind: "foreign"; home: string } | null;
	restartClosed: "noLoop" | "noLogin" | "rights" | null;
	question: SleepQuestion | null;
	outcome: SleepOutcome | null;
	refusal: SleepRefusal | null;
}

export interface ProjectState {
	version: string;
	projectVersion: string | null;
	checkedAt: number;
	root: { state: "found"; path: string } | { state: "notFound"; given: string | null };
	verdict: Verdict;
	components: Component[];
	running: {
		gameServer: PortService;
		loginServer: PortService;
		chatModel: ModelService;
		memoryModel: ModelService;
		database: DatabaseService;
	};
	/** Only while the world can be woken; null - not known. */
	memory: WorldMemory | null;
	/** These four are null without a project folder. */
	serverMemory: ServerMemory | null;
	serverRates: ServerRates | null;
	pages: Pages | null;
	report: ReportState | null;
	/** null without a project folder or without the bot AI model. */
	llmSlots: LlmSlots | null;
	/** null without a project folder. */
	llm: LlmSwitch | null;
	/** null without a project folder. */
	sleep: Sleep | null;
	/** null without a project folder. */
	setup: Setup | null;
	/** The game itself; null without a project folder. */
	client: ClientView | null;
	/** The voice of the companions; null without a project folder. */
	voice: VoiceView | null;
	/** null without a project folder or while the server is not set up. */
	admins: AdminView | null;
	/** The bots that settle the world; null without a project folder. */
	population: PopulationView | null;
	/** These two come only in the answer of a command, and the next check has none. */
	memoryQuestion: MemoryQuestion | null;
	stepFailure: StepFailure | null;
	/** What did not start when the world was woken; file - its name, if it is known. null - no such trouble. */
	startTrouble: { kind: "database" | "file"; file: string | null } | null;
	/** The language models of the folder that work while the world sleeps, as "name (PID)"; failed - they were told to stop more than ten
	 * seconds ago. null - there is nothing to stop now. */
	modelsLeft: { list: string[]; failed: boolean } | null;
}

/** What a button asks of the core. One at a time. */
export type Order =
	/** Made by wakeOrder (windows.ts). anyway - the player knows that the memory may be not enough; showWindows - the servers and the
	 * language models show their windows. */
	| { kind: "wake"; anyway: boolean; showWindows: boolean }
	| { kind: "play" }
	/** variant - the number in the list of the core. */
	| { kind: "setMemory"; variant: number }
	| { kind: "undoMemory" }
	/** Only 1 or 2 gets into the step. */
	| { kind: "setSlots"; slots: 1 | 2 }
	/** Of the file (rates.ts viewRates "changes"); the core takes only plain numbers of the keys it knows. */
	| { kind: "setRates"; values: Record<string, string> }
	| { kind: "undoRates" }
	/** Of this folder; the core does it only while the database is stuck. */
	| { kind: "stopDatabase" }
	/** Of this folder; the core does it only while the world sleeps. */
	| { kind: "stopModels" }
	/** close - and close the launcher when the world sleeps. */
	| { kind: "sleep"; close: boolean }
	| { kind: "restart" }
	/** The countdown of a launcher. */
	| { kind: "cancelStop" }
	/** force - end the game server; false - wait more. */
	| { kind: "answerStuck"; force: boolean }
	/** The world goes on falling asleep, the launcher stays. */
	| { kind: "keepOpen" }
	/** These four only begin the work, its course is in ProjectState.setup. sleep - the player agreed that the world falls asleep first;
	 * llm - with the bot AI model after the server; client - with the game after it; voice - with the voice, the last;
	 * population - the bots ordered with the server, null - none. */
	| { kind: "install"; sleep: boolean; llm: boolean; client: boolean; voice: boolean; population: Waves | null }
	/** Without the server, and the world is not touched; client, voice - and these after it. */
	| { kind: "installLlm"; client: boolean; voice: boolean }
	| { kind: "installClient"; voice: boolean }
	| { kind: "installVoice" }
	/** Only of what comes beside the world: what is downloaded stays. close - and close the launcher after it. */
	| { kind: "stopLoading"; close: boolean }
	/** channel - only for a folder from an archive. */
	| { kind: "update"; sleep: boolean; channel: "main" | "stage" | null }
	/** The update of a folder on a channel to the version of another one; never back. */
	| { kind: "switch"; sleep: boolean; channel: "main" | "stage" }
	/** A work of "Repair"; the world sleeps already. */
	| { kind: "repair"; work: RepairWork }
	/** A step of the wizard in a window of its own, for a database that is a service of Windows; password - it is lost. */
	| { kind: "databaseWindow"; window: "access" | "password" }
	/** The core asks for the folder in a window of Windows: the page tells it no path. */
	| { kind: "useOwnClient" }
	/** The files of the player go back into his game, and it is not started from here any more. */
	| { kind: "forgetClient" }
	/** Windows asks the player for the rights; the answer comes in ProjectState.client. */
	| { kind: "allowEntry" }
	/** Windows asks for the rights, and the answer comes in ProjectState.voice. */
	| { kind: "startVoice" }
	/** Opens the guide to the companions. */
	| { kind: "companionGuide" }
	/** These three only begin the step, its end is in ProjectState.admins. name - one of the last list. */
	| { kind: "listCharacters" }
	| { kind: "giveRights"; name: string }
	| { kind: "takeRights"; name: string }
	/** These two only begin the step, its end is in ProjectState.population. The second cancels an order nobody has come by yet and stops one that goes. */
	| { kind: "orderPopulation"; waves: Waves }
	| { kind: "cancelPopulation" }
	/** Whether the bot AI model starts with the world. */
	| { kind: "useLlm"; on: boolean }
	| { kind: "setupLog" }
	| { kind: "geodataFolder" }
	| { kind: "page"; page: PageName }
	| { kind: "logs" };
export type Busy = Order["kind"];

/** noCore - the page is open outside the launcher. */
export type Failure = { kind: "noCore" } | { kind: "failed"; details: string };

/** Why a work was not begun, and which one. */
export type SetupFailure = StepFailure & { of: Busy };

export interface Check {
	/** The last good answer; null before the first one and after a failure. */
	data: ProjectState | null;
	failure: Failure | null;
	/** Not set by the quiet checks. */
	checking: boolean;
	again: () => void;
	/** What was pressed last and is not over yet. */
	busy: Busy | null;
	/** The page that press opens in the browser. */
	opening: PageName | null;
	/** The last press did nothing: the words of Windows. */
	refused: { order: Order; details: string } | null;
	perform: (order: Order) => void;
	/** The world was not started: the player is asked first. */
	question: MemoryQuestion | null;
	closeQuestion: () => void;
	/** The last change of the server memory did not go well. */
	stepFailure: StepFailure | null;
	/** The last change of the slots of the bot AI model did not go well. */
	slotsFailure: StepFailure | null;
	/** The last press of the switch of the bot AI model did not go well. */
	llmFailure: StepFailure | null;
	/** The folder of the player was not taken, or his files were not put back. */
	clientFailure: StepFailure | null;
	/** The last change of the rates did not go well. */
	ratesFailure: StepFailure | null;
	/** The last stop of the database of the folder did not go well. */
	databaseFailure: StepFailure | null;
	/** The last installation, update or repair was not begun, or the download did not stop. How one that was begun ended is in ProjectState.setup. */
	setupFailure: SetupFailure | null;
	/** The last press of the voice, of the administrator or of the bots that settle the world was not begun; `of` tells whose. */
	pressFailure: SetupFailure | null;
}

/** The commands of the core that answer with the state. */
export type Command =
	| "project_state"
	| "wake_world"
	| "play"
	| "set_server_memory"
	| "undo_server_memory"
	| "set_llm_slots"
	| "set_server_rates"
	| "undo_server_rates"
	| "stop_database"
	| "stop_models"
	| "sleep_world"
	| "restart_world"
	| "cancel_world_stop"
	| "answer_stuck"
	| "keep_launcher_open"
	| "install_server"
	| "install_llm"
	| "install_client"
	| "install_voice"
	| "stop_loading"
	| "use_own_client"
	| "forget_client"
	| "allow_entry"
	| "start_voice"
	| "open_companion_guide"
	| "list_characters"
	| "give_rights"
	| "take_rights"
	| "order_population"
	| "cancel_population"
	| "use_llm"
	| "update_project"
	| "switch_channel"
	| "repair_server"
	| "open_database_window"
	| "open_setup_log"
	| "open_geodata_folder"
	| "open_page"
	| "open_logs";

export interface Core extends SettingsCore {
	state: (command: Command, args?: Record<string, unknown>) => Promise<ProjectState>;
	/** null - it was made and opened. */
	report: () => Promise<StepFailure | null>;
	/** Asks GitHub for the number of the last version, nothing more. */
	checkUpdate: () => Promise<UpdateAnswer>;
	/** The numbers of the channels, whatever the folder is. */
	checkChannels: () => Promise<UpdateAnswer>;
	checkLauncher: () => Promise<LauncherAnswer>;
	/** The page of this version on GitHub, in the browser. */
	openLauncherPage: (version: string) => Promise<void>;
	/** A page of about.json in the browser, by its id. */
	openLink: (id: string) => Promise<void>;
}

class NoCoreError extends Error {}

const ask = <T,>(command: string, args?: Record<string, unknown>): Promise<T> =>
	isTauri() ? invoke<T>(command, args) : Promise.reject(new NoCoreError());

export const LAUNCHER: Core = {
	state: ask,
	report: () => ask("make_report"),
	checkUpdate: () => ask("check_update"),
	checkChannels: () => ask("check_channels"),
	checkLauncher: () => ask("check_launcher"),
	openLauncherPage: (version) => ask("open_launcher_page", { version }),
	openLink: (id) => ask("open_link", { id }),
	settings: () => ask("author_settings"),
	setSetting: (key, value) => ask("set_author_setting", { key, value }),
	worldAction: (action) => ask("world_action", { action }),
};

const COMMANDS: Record<Busy, Command> = {
	wake: "wake_world",
	play: "play",
	setMemory: "set_server_memory",
	undoMemory: "undo_server_memory",
	setSlots: "set_llm_slots",
	setRates: "set_server_rates",
	undoRates: "undo_server_rates",
	stopDatabase: "stop_database",
	stopModels: "stop_models",
	sleep: "sleep_world",
	restart: "restart_world",
	cancelStop: "cancel_world_stop",
	answerStuck: "answer_stuck",
	keepOpen: "keep_launcher_open",
	install: "install_server",
	installLlm: "install_llm",
	installClient: "install_client",
	installVoice: "install_voice",
	stopLoading: "stop_loading",
	useOwnClient: "use_own_client",
	forgetClient: "forget_client",
	allowEntry: "allow_entry",
	startVoice: "start_voice",
	companionGuide: "open_companion_guide",
	listCharacters: "list_characters",
	giveRights: "give_rights",
	takeRights: "take_rights",
	orderPopulation: "order_population",
	cancelPopulation: "cancel_population",
	useLlm: "use_llm",
	update: "update_project",
	switch: "switch_channel",
	repair: "repair_server",
	databaseWindow: "open_database_window",
	setupLog: "open_setup_log",
	geodataFolder: "open_geodata_folder",
	page: "open_page",
	logs: "open_logs",
};
/** The game shows its window only after a while: a second click in the meantime would open a second game. */
const GAME_OPENS_MS = 5_000;

function failureOf(error: unknown): Failure {
	return error instanceof NoCoreError ? { kind: "noCore" } : { kind: "failed", details: String(error) };
}

type Answer = Pick<Check, "data" | "failure">;

/** The words of Windows belong to the state in which the button was pressed. */
interface Refusal {
	order: Order;
	details: string;
	world: World | undefined;
}

export function useProject({ state: load }: Core): Check {
	const [answer, setAnswer] = useState<Answer>({ data: null, failure: null });
	const [checking, setChecking] = useState(true);
	const [busy, setBusy] = useState<Busy | null>(null);
	const [opening, setOpening] = useState<PageName | null>(null);
	const [refused, setRefused] = useState<Refusal | null>(null);
	const [question, setQuestion] = useState<MemoryQuestion | null>(null);
	const [stepFailure, setStepFailure] = useState<StepFailure | null>(null);
	const [slotsFailure, setSlotsFailure] = useState<StepFailure | null>(null);
	const [llmFailure, setLlmFailure] = useState<StepFailure | null>(null);
	const [clientFailure, setClientFailure] = useState<StepFailure | null>(null);
	const [ratesFailure, setRatesFailure] = useState<StepFailure | null>(null);
	const [databaseFailure, setDatabaseFailure] = useState<StepFailure | null>(null);
	const [setupFailure, setSetupFailure] = useState<SetupFailure | null>(null);
	const [pressFailure, setPressFailure] = useState<SetupFailure | null>(null);
	const rechecker = useRef<Rechecker | null>(null);
	const answers = useRef(new Answers<Answer>());
	/** The last known state: a check that failed does not change what loads. */
	const last = useRef<ProjectState | null>(null);
	/** Two quick clicks come before the page is drawn again. */
	const pressed = useRef(false);

	const show = useCallback((next: Answer) => {
		last.current = next.data ?? last.current;
		setAnswer(next);
		setRefused((last) => (last && last.world === next.data?.verdict.world ? last : null));
		setDatabaseFailure((last) => failureAfter(last, next.data));
		setSetupFailure((last) => (last && keepsFailure(last, next.data?.setup?.job ?? null) ? last : null));
	}, []);

	useEffect(() => {
		let gone = false;
		const ask = () =>
			load("project_state").then(
				(data): Answer => ({ data, failure: null }),
				(error: unknown): Answer => ({ data: null, failure: failureOf(error) }),
			);
		const check = async (quiet: boolean) => {
			if (!quiet) {
				setChecking(true);
			}
			const next = await answers.current.ofCheck(ask);
			if (gone) {
				return;
			}
			if (next) {
				show(next);
			}
			if (!quiet) {
				setChecking(false);
			}
		};
		const visible = () => document.visibilityState === "visible";
		const current = new Rechecker({
			check,
			wanted: () => mayLook(visible(), last.current),
			pause: () => pauseAfter(last.current, visible()),
		});
		rechecker.current = current;
		const onFocus = () => current.focus();
		const onVisibility = () => visible() && current.shown();
		window.addEventListener("focus", onFocus);
		document.addEventListener("visibilitychange", onVisibility);
		current.press();
		return () => {
			gone = true;
			current.stop();
			window.removeEventListener("focus", onFocus);
			document.removeEventListener("visibilitychange", onVisibility);
		};
	}, [load, show]);

	const again = useCallback(() => {
		setChecking(true);
		rechecker.current?.press();
	}, []);

	const perform = useCallback(
		async (order: Order) => {
			if (pressed.current) {
				return;
			}
			const { kind } = order;
			pressed.current = true;
			setBusy(kind);
			setOpening(order.kind === "page" ? order.page : null);
			setRefused(null);
			setSetupFailure(null);
			setPressFailure(null);
			if (kind === "setMemory" || kind === "undoMemory") {
				setStepFailure(null);
			} else if (kind === "setSlots") {
				setSlotsFailure(null);
			} else if (kind === "useLlm" || kind === "installLlm") {
				setLlmFailure(null);
			} else if (changesClient(kind) || kind === "installClient" || kind === "allowEntry") {
				setClientFailure(null);
			} else if (changesRates(kind)) {
				setRatesFailure(null);
			} else if (kind === "stopDatabase") {
				setDatabaseFailure(null);
			}
			const gameOpens = new Promise((done) => setTimeout(done, kind === "play" ? GAME_OPENS_MS : 0));
			try {
				const data = await answers.current.ofCommand(() => load(COMMANDS[kind], argsOf(order)));
				show({ data, failure: null });
				setQuestion(data.memoryQuestion);
				// Of this press only: opening a page says nothing of the memory, and the slots, the switch, the rates and the database have their own places.
				if (kind === "setSlots") {
					setSlotsFailure(data.stepFailure);
				} else if (kind === "useLlm") {
					setLlmFailure(data.stepFailure);
				} else if (changesClient(kind)) {
					setClientFailure(data.stepFailure);
				} else if (changesRates(kind)) {
					setRatesFailure(data.stepFailure);
				} else if (kind === "stopDatabase") {
					setDatabaseFailure(failureAfter(data.stepFailure, data));
				} else if (startsJob(kind) || getsAside(kind) || kind === "stopLoading") {
					setSetupFailure(data.stepFailure && { ...data.stepFailure, of: kind });
				} else if (saysItself(kind)) {
					setPressFailure(data.stepFailure && { ...data.stepFailure, of: kind });
				} else {
					setStepFailure((last) => data.stepFailure ?? last);
				}
				// Before the wait: the world wakes, and the next check comes soon.
				rechecker.current?.answered();
				await gameOpens;
			} catch (error) {
				const details = String(error);
				if (kind === "stopDatabase") {
					setDatabaseFailure({ kind: "failed", details });
				} else {
					setRefused({ order, details, world: last.current?.verdict.world });
				}
				rechecker.current?.answered();
			}
			pressed.current = false;
			setBusy(null);
			setOpening(null);
		},
		[load, show],
	);

	const closeQuestion = useCallback(() => setQuestion(null), []);

	return { ...answer, checking, again, busy, opening, refused, perform, question, closeQuestion, stepFailure, slotsFailure, llmFailure, clientFailure, ratesFailure, databaseFailure, setupFailure, pressFailure };
}

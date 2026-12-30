// Invented answers of the core for the look of the pages: `npm run dev`, then http://localhost:1420/?demo=blocked.
// Development only: main.tsx loads this file under import.meta.env.DEV, the release build does not have it. The verdicts are
// written by hand: the real ones are made and tested in src-tauri\src\verdict.rs.
// The settings of the bots (screen "Settings"): &settings=live | asleep | noFile | foreign | notServed | off | saving | refused |
// unknown | strange | own; without it they follow the pages of the demo. The other parts of the live world: demoWorld.ts.
import type {
	Activity,
	Command,
	Component,
	ComponentId,
	Core,
	DatabaseService,
	Fix,
	LocalDatabase,
	LlmSlots,
	LlmSwitch,
	Message,
	ModelService,
	Pages,
	PortService,
	ProjectState,
	RepairWork,
	ServerMemory,
	ServerRates,
	Sleep,
	SleepOutcome,
	StepFailure,
	Verdict,
	WizardStep,
} from "./project";
import { which } from "./aside";
import type { AuthorSettings, Bounds, Kind, Row, ScreenState, SettingAnswer, SettingsCore, Tab, Unit } from "./authorSettings";
import { CLIENT_DEMOS, CLOSED_GAME, clientPart, demoClient, GAME_HERE, gameOf, NO_GAME } from "./demoClient";
import { demoModels, MODELS_DEMOS } from "./demoModels";
import { demoGitHub, demoLauncher, demoRepair, demoWork, NO_REPAIRS, ofArchive, SETUP_DEMOS, SETUP_NO_MODEL, SETUP_READY } from "./demoSetup";
import { demoPopulation, POPULATION_DEMOS, populationOf } from "./demoPopulation";
import { adminsOf, demoVoice, VOICE_DEMOS, voiceOf } from "./demoVoice";
import { demoWorld } from "./demoWorld";
import type { Waves } from "./population";
import type { RateValues } from "./rates";

const BADGE = "ДЕМО / DEMO";
const GB = 2 ** 30;
type Loader = (command: Command) => Promise<ProjectState>;
function message(key: string, args: Message["args"] = {}): Message {
	return { key, args };
}

function wizard(step: WizardStep): Fix {
	return { kind: "wizard", step };
}

function component(id: ComponentId, fix: Fix, messages: Message[], more: Partial<Component> = {}): Component {
	return { id, state: "ok", launchPart: false, blocksLaunch: false, optional: false, remark: null, messages, fix, ...more };
}

const GOOD: Component[] = [
	component("core", wizard("build"), [message("core.ok")], { launchPart: true }),
	component("database", wizard("db"), [message("database.ok")], { launchPart: true }),
	component("geodata", wizard("geo"), [message("geodata.ok", { count: 139 })]),
	component("bots", wizard("bots"), [message("bots.ok")], { launchPart: true }),
	component("llm", { kind: "localAi" }, [message("llm.ok"), message("llm.bigNo")]),
	component("voice", { kind: "file", file: "setup\\25_voice.bat" }, [message("voice.none")], { state: "missing", optional: true }),
	component("client", { kind: "client" }, [message("client.ok")]),
];

function withChanges(changes: Partial<Record<ComponentId, Partial<Component>>>): Component[] {
	return GOOD.map((good) => ({ ...good, ...changes[good.id] }));
}

const NO_LLM: Partial<Component> = {
	state: "missing",
	remark: "llm",
	messages: [message("llm.parts", { parts: ["engine", "chatModel"] }), message("llm.bigNo")],
};

/** An older version of the project: only the wizard knows its step. */
const NO_LLM_STEP: Partial<Component> = { ...NO_LLM, remark: "llmWizard", fix: wizard("llm") };

const STALE = withChanges({
	bots: {
		state: "attention",
		remark: "botsStale",
		messages: [
			message("bots.changed", {
				count: 14,
				files: ["kb\\class_gear.json", "src\\aibots\\AiCompanionService.java", "src\\datapack\\stats\\npcs\\custom\\EpicDoubles.xml"],
			}),
		],
	},
	llm: NO_LLM,
	voice: { state: "attention", fix: wizard("voice"), messages: [message("voice.partial", { missing: 2, total: 7 })] },
});

const BLOCKED = withChanges({
	core: {
		state: "missing",
		blocksLaunch: true,
		remark: "coreParts",
		messages: [message("core.parts", { parts: ["jdk", "ant", "mobius"] })],
	},
	database: { state: "missing", blocksLaunch: true, messages: [message("database.noServer")] },
	geodata: { state: "missing", remark: "geodataNone", messages: [message("geodata.none")] },
	bots: {
		state: "missing",
		blocksLaunch: true,
		remark: "botsNoKb",
		messages: [message("bots.notBuilt"), message("bots.noKb")],
	},
	llm: NO_LLM,
	client: clientPart(NO_GAME, { kind: "client" }),
});

const NO_CLIENT = withChanges({
	client: clientPart(CLOSED_GAME, { kind: "client" }),
});

const OCCUPIED: PortService = { activity: "occupied", port: 7777, occupiedBy: "AnotherProgram.exe" };

function service(activity: Activity, port: number): PortService {
	return { activity, port, occupiedBy: null };
}

function model(activity: Activity, port: number, installed = true, switchedOff = false): ModelService {
	return { ...service(activity, port), installed, switchedOff };
}

const MODELS = { chatModel: model("running", 8080), memoryModel: model("running", 8081) };
const ALL = { gameServer: service("running", 7777), loginServer: service("running", 2106), ...MODELS };
/** Minutes after the start: the world still loads, the language models are ready. */
const LOADING = { ...ALL, gameServer: service("starting", 7777) };

function limitOf(gb: number): ServerMemory["limit"] {
	return { kind: "set", bytes: gb * GB };
}

const SIZES = [4, 6, 8, 12, 16];
const botsAt = (gb: number) => gb * 60 - 90;

/** The card of the settings on a computer with so many GB, where the variants up to `most` can be chosen. */
function serverMemory(total: number, most: number, advised: number, changes: Partial<ServerMemory> = {}): ServerMemory {
	return {
		limit: limitOf(4),
		// Windows shows a little less than the box says.
		total: (total - 0.1) * GB,
		variants: SIZES.map((gb) => ({ gb, bots: botsAt(gb), available: gb <= most, advised: gb === advised })),
		canUndo: false,
		outOfMemory: false,
		locked: null,
		...changes,
	};
}

const BIG_PC = serverMemory(64, 16, 12, { limit: limitOf(12), canUndo: true });
const SMALL_PC = serverMemory(16, 7, 6);

/** The memory that carries so many bots, on a computer with 16 GB; without a server there is no file of it. */
function memoryFor(most: number | null, installed: boolean): ServerMemory {
	const limit: ServerMemory["limit"] = installed && most !== null ? limitOf((most + 90) / 60) : { kind: "unknown" };
	return { ...SMALL_PC, limit, locked: installed ? null : "noSetting" };
}

/** The bot AI model with this file of slots; `running` - the slots of the model at work. */
function llmSlots(setting: LlmSlots["setting"], running: number | null = null, changes: Partial<LlmSlots> = {}): LlmSlots {
	const file = setting.kind === "slots" ? setting.slots : null;
	const differs = running !== null && file !== null && running !== file;
	return { setting, running, outOfMemory: false, failedWith: null, changedSince: false, differs, locked: null, ...changes };
}

/** The rates of the project; &demo=ratesOwn has numbers of its own. */
const PROJECT_RATES: ServerRates = {
	values: {
		RateXp: "25",
		RateSp: "25",
		RatePartyXp: "1",
		RatePartySp: "1",
		PetXpRate: "1",
		ADENA: "25",
		DeathDropChanceMultiplier: "5",
		DeathDropAmountMultiplier: "5",
		SpoilDropChanceMultiplier: "1",
		SpoilDropAmountMultiplier: "25",
		DropMaxOccurrencesNormal: "2",
		RateQuestRewardXP: "2",
		RateQuestRewardSP: "2",
		RateQuestRewardAdena: "2",
		RateQuestReward: "1",
		RaidDropChanceMultiplier: "2",
		RaidDropAmountMultiplier: "1",
		RateDropManor: "3",
	},
	canUndo: false,
	locked: null,
};

function ratesWith(values: RateValues, changes: Partial<ServerRates> = {}): ServerRates {
	return { ...PROJECT_RATES, ...changes, values: { ...PROJECT_RATES.values, ...values } };
}

const LLM_ON: LlmSwitch = { installed: true, on: true, locked: null };
const TWO_SLOTS = llmSlots({ kind: "slots", slots: 2 });
const ONE_SLOT = llmSlots({ kind: "slots", slots: 1 });

/** The game folder has a database of its own. */
function local(activity: Activity, changes: Partial<LocalDatabase> = {}): { database: DatabaseService } {
	const own = { port: 3316, occupiedBy: null, ready: true, stuck: false, ...changes };
	return { database: { activity, processes: [], ports: null, local: own } };
}

const LOCAL_GOOD = withChanges({ database: { messages: [message("database.localOk")] } });

const RATES_FAILURE: StepFailure = {
	kind: "failed",
	details: "SETUP 33 FAILED: The process cannot access the file 'C:\\L2SinglePlayer\\server\\game\\config\\Rates.ini' because it is being used by another process.",
};

const DATABASE_FAILURE: StepFailure = {
	kind: "failed",
	details: "SETUP 32 FAILED (local database, -Stop): step 02 works with the local database now (PID 4242), then run setup\\32_local_db_stop.bat again. The database was not stopped.",
};

function pages(state: Pages["state"], occupiedBy: string | null = null): Pages {
	return { state, port: state === "off" || state === "neverStarted" ? null : 8787, occupiedBy };
}

/** A computer with 16 GB, a browser and something else open. */
const SHORT: ProjectState["memory"] = { need: 14.98 * GB, free: 6.25 * GB, total: 15.9 * GB, short: true };
const PROGRAMS = [
	{ name: "chrome", bytes: 5.52 * GB },
	{ name: "Discord", bytes: 1.1 * GB },
	{ name: "steamwebhelper", bytes: 0.97 * GB },
];

const STEP_FAILURES: Record<"stepError" | "stepTimeout" | "stepForbidden", StepFailure> = {
	stepError: {
		kind: "failed",
		details: "SETUP 21 FAILED: -Gb 12 is out of range: this PC has 15 GB of RAM, the Game server may get 2..7 GB.",
	},
	stepTimeout: { kind: "timedOut", details: null },
	stepForbidden: { kind: "notStarted", details: "exit code 1" },
};

const SLOTS_FAILURE: StepFailure = {
	kind: "failed",
	details: "SETUP 30 FAILED: Not found: C:\\L2SinglePlayer\\llm - the language models are not installed here (the wizard step 'Language model'). Nothing was changed.",
};

const LLM_SWITCH_FAILURE: StepFailure = {
	kind: "failed",
	details: "SETUP 34 FAILED: Access to the path 'C:\\L2SinglePlayer\\llm\\off.txt' is denied. Nothing was changed.",
};

interface Changes extends Partial<Pick<ProjectState, "client" | "voice" | "admins" | "population">> {
	verdict?: Partial<Verdict>;
	running?: Partial<ProjectState["running"]>;
	components?: Component[];
	root?: ProjectState["root"];
	projectVersion?: string | null;
	memory?: ProjectState["memory"];
	startTrouble?: ProjectState["startTrouble"];
	modelsLeft?: ProjectState["modelsLeft"];
	serverMemory?: ServerMemory | null;
	pages?: Pages | null;
	report?: ProjectState["report"];
	llmSlots?: LlmSlots | null;
	llm?: LlmSwitch | null;
	serverRates?: ServerRates | null;
	sleep?: Sleep | null;
	setup?: ProjectState["setup"];
}

/** Nothing goes on and there are no buttons: the world does not work. */
const NO_SLEEP: Sleep = {
	stage: "idle",
	kind: null,
	by: null,
	left: null,
	busy: false,
	closing: false,
	noticed: false,
	canSleep: false,
	canRestart: false,
	canCancel: false,
	closed: null,
	restartClosed: null,
	question: null,
	outcome: null,
	refusal: null,
};
/** The world works, and its server has the paths. */
const AWAKE: Sleep = { ...NO_SLEEP, canSleep: true, canRestart: true };

/** What the core says of the pages and of the settings while the servers do this. */
const BY_WORLD: Partial<Record<Verdict["world"], Pick<ProjectState, "pages" | "serverMemory"> & Partial<Pick<ProjectState, "serverRates" | "llm" | "sleep" | "setup" | "voice" | "admins" | "population">>>> = {
	running: { pages: pages("open"), serverMemory: { ...BIG_PC, locked: "world" }, sleep: AWAKE },
	loginStopped: {
		pages: pages("open"),
		serverMemory: { ...BIG_PC, locked: "world" },
		sleep: { ...AWAKE, canRestart: false, restartClosed: "noLogin" },
	},
	databaseLost: { pages: pages("open"), serverMemory: { ...BIG_PC, locked: "world" }, sleep: AWAKE },
	starting: { pages: pages("waking"), serverMemory: { ...BIG_PC, locked: "world" } },
	stopping: { pages: pages("asleep"), serverMemory: { ...BIG_PC, locked: "world" } },
	restarting: { pages: pages("asleep"), serverMemory: { ...BIG_PC, locked: "world" } },
	gameStopped: { pages: pages("asleep"), serverMemory: { ...BIG_PC, locked: "world" } },
	occupied: { pages: pages("asleep"), serverMemory: { ...BIG_PC, locked: "occupied" } },
	unknown: { pages: pages("unknown"), serverMemory: { ...BIG_PC, locked: "unknown" } },
	updating: { pages: pages("asleep"), serverMemory: { ...BIG_PC, locked: "updating" }, setup: { ...SETUP_READY, closed: "busy" } },
	installing: { pages: pages("neverStarted"), serverMemory: { ...BIG_PC, locked: "updating" } },
	blocked: {
		pages: pages("neverStarted"),
		serverMemory: { ...BIG_PC, limit: { kind: "unknown" }, canUndo: false, locked: "noSetting" },
	},
	noRoot: { pages: null, serverMemory: null, serverRates: null, llm: null, sleep: null, setup: null, voice: null, admins: null, population: null },
};

function answer({ verdict, running, ...rest }: Changes): Loader {
	return async () => ({
		version: "0.1.0-beta.2",
		projectVersion: "2026.12.10.5",
		checkedAt: Date.now(),
		root: { state: "found", path: "C:\\L2SinglePlayer" },
		verdict: {
			world: "ready",
			tone: "attention",
			ready: true,
			clientReady: true,
			action: null,
			wakeFailed: false,
			blocking: [],
			remarks: [],
			partsReady: 3,
			partsTotal: 3,
			occupied: null,
			missingFiles: [],
			...verdict,
		},
		components: GOOD,
		memory: null,
		serverMemory: BIG_PC,
		pages: pages("asleep"),
		report: { state: "ready", logs: true },
		llmSlots: TWO_SLOTS,
		llm: LLM_ON,
		serverRates: PROJECT_RATES,
		sleep: NO_SLEEP,
		setup: SETUP_READY,
		client: verdict?.clientReady === false ? CLOSED_GAME : GAME_HERE, voice: voiceOf({ setup: SETUP_READY }), admins: adminsOf({ setup: SETUP_READY }), population: populationOf({ setup: SETUP_READY }),
		memoryQuestion: null,
		stepFailure: null,
		startTrouble: null,
		modelsLeft: null,
		...(verdict?.world && BY_WORLD[verdict.world]),
		running: {
			gameServer: service("stopped", 7777),
			loginServer: service("stopped", 2106),
			chatModel: model("stopped", 8080),
			memoryModel: model("stopped", 8081),
			database: { activity: "running", processes: ["mariadbd.exe"], ports: [3306], local: null },
			...running,
		},
		...rest,
	});
}

const READY: Partial<Verdict> = { tone: "quiet", action: "wake" };
const STARTING = answer({ verdict: { world: "starting", tone: "quiet" }, running: LOADING });

const PLAYS: Partial<Verdict> = { world: "running", tone: "ok", action: "play" };

/** The world that works, falls asleep or restarts, with these changes of its sleep. */
function sleeping(world: "running" | "stopping" | "restarting", changes: Partial<Sleep>): Loader {
	const works = world === "running";
	return answer({
		verdict: works ? PLAYS : { world, tone: "quiet" },
		running: ALL,
		sleep: { ...(works ? AWAKE : NO_SLEEP), ...changes },
	});
}

const FALLS: Partial<Sleep> = { kind: "stop", busy: true };
const RESTARTS: Partial<Sleep> = { kind: "restart", busy: true };

function slept(outcome: SleepOutcome): Loader {
	return answer({ verdict: READY, sleep: { ...NO_SLEEP, outcome } });
}

/** By a clock of its own, so that the buttons can be tried: the countdown, the saving, the end. */
function countsDown(kind: "stop" | "restart", closing: boolean): Loader {
	const from = Date.now();
	const world = kind === "stop" ? "stopping" : "restarting";
	const course = { kind, busy: true, closing } as const;
	return (command) => {
		const passed = (Date.now() - from) / 1000;
		if (passed < 15) {
			const left = Math.ceil(15 - passed);
			return sleeping(world, { ...course, stage: "countdown", by: "console", left, canCancel: left >= 2 })(command);
		}
		if (passed < 21) {
			return sleeping(world, { ...course, stage: "saving" })(command);
		}
		if (passed < 25) {
			return sleeping(world, { ...course, stage: kind === "stop" ? "rest" : "loading" })(command);
		}
		return kind === "stop"
			? slept({ kind: "asleep", saved: "yes", left: [], unread: [] })(command)
			: sleeping("running", { outcome: { kind: "restarted" } })(command);
	};
}

function endsByForce(): Loader {
	const from = Date.now();
	return (command) => {
		const passed = Date.now() - from;
		return passed < 5000
			? sleeping("stopping", { ...FALLS, stage: passed < 2500 ? "forcing" : "rest" })(command)
			: slept({ kind: "asleep", saved: "forced", left: [], unread: [] })(command);
	};
}

/** The pages "Setup" and the game (demoSetup.ts, demoClient.ts): the steps close the settings that start steps of their own. */
const SETUPS = Object.entries({ ...SETUP_DEMOS, ...CLIENT_DEMOS, ...VOICE_DEMOS, ...POPULATION_DEMOS }).map(([name, demo]): [string, Loader] => {
	const { setup, verdict, parts, llm: changes } = demo;
	const client = gameOf(demo);
	const part = clientPart(client, client.locked === "noStep" ? wizard("client") : { kind: "client" });
	const llm: LlmSwitch = { ...LLM_ON, installed: setup.install.llm === null, locked: setup.job ? "updating" : setup.closed === "llmElsewhere" ? "llmElsewhere" : null, ...changes };
	const here = llm.installed ? {} : { llmSlots: null };
	const holds = setup.job !== null && !setup.job.background;
	const locked = holds ? { llmSlots: { ...TWO_SLOTS, locked: "updating" }, serverRates: ratesWith({}, { locked: "updating" }) } as const : {};
	const bare = { components: BLOCKED.map((one) => (one.id === "client" ? { ...one, ...part } : one)), llmSlots: null, running: { chatModel: model("stopped", 8080, false), memoryModel: model("stopped", 8081, false, true) } };
	const models = { chatModel: model("stopped", 8080, llm.installed, llm.installed && !llm.on), memoryModel: model("stopped", 8081, false, true) };
	const partly = {
		components: withChanges({
			client: part,
			...(verdict.remarks?.includes("geodataNone") && { geodata: { state: "missing", messages: [message("geodata.none")], fix: setup.install.geodata === "download" ? { kind: "setup" } : wizard("geo") } }),
			...(verdict.remarks?.includes("geodataCut") && { geodata: { state: "missing", messages: [message("geodata.cut", { count: 57 })], fix: { kind: "setup" } } }),
			...(!llm.installed && { llm: verdict.remarks?.includes("llmWizard") ? NO_LLM_STEP : llm.on ? NO_LLM : { ...NO_LLM, remark: null } }),
			...(llm.installed && !llm.on && { llm: { messages: [message("llm.off")] } }),
		}),
		running: parts === "works" ? { ...ALL, ...(!llm.installed && models) } : verdict.world === "running" ? { ...ALL, ...models } : models,
	};
	const memory = demo.population && { serverMemory: memoryFor(populationOf(demo).most, parts !== "none") };
	return [name, answer({ setup: parts === "none" ? { ...setup, repair: NO_REPAIRS } : setup, verdict, llm, client, voice: voiceOf(demo), admins: adminsOf(demo), population: populationOf(demo), ...memory, ...here, ...locked, ...(parts === "none" ? bare : partly) })];
});

/** The world sleeps, and its language models may be still at work (demoModels.ts). */
const LEFT = Object.entries(MODELS_DEMOS).map(([name, { modelsLeft, sleep }]): [string, Loader] => [
	name,
	answer({ verdict: READY, running: modelsLeft ? MODELS : {}, modelsLeft, sleep: { ...NO_SLEEP, ...sleep } }),
]);

const DEMOS: Record<string, Loader | undefined> = {
	...Object.fromEntries([...SETUPS, ...LEFT]),
	/** The world is put to sleep from the launcher. The seconds stand here; they go after a press in ?demo=runningClean. */
	sleepCountdown: sleeping("stopping", { ...FALLS, stage: "countdown", by: "console", left: 9, canCancel: true }),
	/** The launcher was opened again in the middle of its own countdown. */
	sleepReopened: sleeping("running", { stage: "countdown", kind: "stop", by: "console", left: 9, canRestart: false, canCancel: true }),
	/** From the window of the server or by a GM. */
	sleepOther: sleeping("running", { stage: "countdown", kind: "stop", by: "other", left: 47, canRestart: false }),
	sleepOtherJoined: sleeping("stopping", { ...FALLS, stage: "countdown", by: "other", left: 41 }),
	sleepOtherRestart: sleeping("running", { stage: "countdown", kind: "restart", by: "other", left: 47, canSleep: false, canRestart: false }),
	sleepCancelling: sleeping("stopping", { ...FALLS, stage: "cancelling" }),
	sleepSaving: sleeping("stopping", { ...FALLS, stage: "saving" }),
	sleepRest: sleeping("stopping", { ...FALLS, stage: "rest" }),
	sleepForcing: sleeping("stopping", { ...FALLS, stage: "forcing" }),
	/** "Put to sleep and close" in the middle of it. */
	sleepClosing: sleeping("stopping", { ...FALLS, stage: "countdown", by: "console", left: 9, canCancel: true, closing: true }),
	sleepClosingSaving: sleeping("stopping", { ...FALLS, stage: "saving", closing: true }),
	/** With &question - the cross while this question is open. */
	sleepSlow: sleeping("stopping", { ...FALLS, stage: "saving", question: { why: "slow", forceFailed: false } }),
	sleepBroken: sleeping("stopping", { ...FALLS, stage: "broken", question: { why: "broken", forceFailed: false } }),
	sleepForceFailed: sleeping("stopping", { ...FALLS, stage: "saving", question: { why: "slow", forceFailed: true } }),
	sleepCancelled: sleeping("running", { outcome: { kind: "cancelled" } }),
	sleepNotStarted: sleeping("running", { outcome: { kind: "notStarted" } }),
	sleepRefused: sleeping("running", { refusal: { kind: "server", text: "отсчёт уже идёт" } }),
	asleep: slept({ kind: "asleep", saved: "yes", left: [], unread: [] }),
	asleepUnknown: slept({ kind: "asleep", saved: "unknown", left: [], unread: [] }),
	asleepForced: slept({ kind: "asleep", saved: "forced", left: [], unread: [] }),
	restartCountdown: sleeping("restarting", { ...RESTARTS, stage: "countdown", by: "console", left: 9, canCancel: true }),
	restartSaving: sleeping("restarting", { ...RESTARTS, stage: "saving" }),
	restartLoading: sleeping("restarting", { ...RESTARTS, stage: "loading" }),
	/** The old server does not end. */
	restartStuck: sleeping("restarting", { ...RESTARTS, stage: "saving", question: { why: "slow", forceFailed: false } }),
	/** The new one does not answer. */
	restartSlow: sleeping("restarting", { ...RESTARTS, stage: "loading", question: { why: "slowStart", forceFailed: false } }),
	restarted: sleeping("running", { outcome: { kind: "restarted" } }),
	/** The start file of the game server does not start it again. */
	restartNoLoop: sleeping("running", { canRestart: false, restartClosed: "noLoop" }),
	/** Under step 38. */
	restartRights: sleeping("running", { canRestart: false, restartClosed: "rights" }),
	/** A version of the project without the paths. */
	sleepNotServed: sleeping("running", { ...NO_SLEEP, closed: { kind: "notServed" } }),
	sleepNoAnswer: sleeping("running", { ...NO_SLEEP, closed: { kind: "noAnswer" } }),
	sleepBlind: sleeping("running", { ...NO_SLEEP, closed: { kind: "blind", why: "нет поля Shutdown._shutdownMode" } }),
	sleepForeign: sleeping("running", { ...NO_SLEEP, closed: { kind: "foreign", home: "D:\\OtherGame\\server\\game" } }),
	ready: answer({ verdict: READY, memory: { need: 23 * GB, free: 41.3 * GB, total: 63.9 * GB, short: false } }),
	/** The memory is not enough: "Wake" asks first. */
	shortage: answer({ verdict: READY, memory: SHORT, serverMemory: SMALL_PC }),
	/** The same, nothing heavy runs, and the server once ran out of memory. */
	shortageQuiet: answer({ verdict: READY, memory: SHORT, serverMemory: { ...SMALL_PC, outOfMemory: true } }),
	/** The size was not read: no question, "unknown" in the settings. */
	memoryUnknown: answer({ verdict: READY, serverMemory: { ...BIG_PC, limit: { kind: "unknown" }, locked: "noSetting" } }),
	/** No -Xmx in the file. */
	memoryAbsent: answer({ verdict: READY, serverMemory: { ...BIG_PC, limit: { kind: "absent" }, canUndo: false, locked: "noSetting" } }),
	/** 12 GB: even the smallest size is too much, and it is set. */
	tinyPc: answer({ verdict: READY, serverMemory: serverMemory(12, 3, 0) }),
	ownSize: answer({ verdict: READY, serverMemory: { ...BIG_PC, limit: limitOf(10) } }),
	outOfMemory: answer({ verdict: READY, serverMemory: serverMemory(32, 16, 12, { outOfMemory: true }) }),
	/** "Apply" fails. */
	stepError: answer({ verdict: READY, serverMemory: BIG_PC }),
	stepTimeout: answer({ verdict: READY, serverMemory: BIG_PC }),
	/** The scripts are forbidden on this computer. */
	stepForbidden: answer({ verdict: READY, serverMemory: BIG_PC }),
	/** The Intelligence screen: the slots of the bot AI model. */
	slotsTwo: answer({ verdict: READY, llmSlots: TWO_SLOTS }),
	slotsOne: answer({ verdict: READY, llmSlots: ONE_SLOT }),
	/** The file says one slot, the model at work was started with two. */
	slotsDiffers: answer({ verdict: PLAYS, running: ALL, pages: pages("open"), llmSlots: llmSlots({ kind: "slots", slots: 1 }, 2) }),
	/** The video memory was short at the last start, with two slots (the file is not newer than the log). */
	slotsShort: answer({ verdict: READY, llmSlots: { ...TWO_SLOTS, outOfMemory: true, failedWith: 2 } }),
	/** Short even with one slot: the file says one and is not newer than the log. */
	slotsShortOne: answer({ verdict: READY, llmSlots: { ...ONE_SLOT, outOfMemory: true, failedWith: 1 } }),
	/** Short at the last start, and one slot was applied after it: no advice until the next start. */
	slotsShortChanged: answer({ verdict: READY, llmSlots: { ...ONE_SLOT, outOfMemory: true, changedSince: true } }),
	/** Something else than 1 or 2 in llm\slots_4b.txt. */
	slotsOwn: answer({ verdict: PLAYS, running: ALL, pages: pages("open"), llmSlots: llmSlots({ kind: "own", text: "3" }, 3) }),
	/** "Apply" fails. */
	slotsStepError: answer({ verdict: READY, llmSlots: TWO_SLOTS }),
	/** An older version of the project: no step 30. */
	slotsNoStep: answer({ verdict: READY, llmSlots: { ...TWO_SLOTS, locked: "noStep" } }),
	/** Numbers of its own: the drop is not by the rule, a party and a pet have their own rates. */
	ratesOwn: answer({
		verdict: PLAYS,
		running: ALL,
		pages: pages("open"),
		serverRates: ratesWith({ RateXp: "3", RatePartyXp: "1.66666667", PetXpRate: "0.5", SpoilDropAmountMultiplier: "7" }, { canUndo: true }),
	}),
	/** "Save" fails. */
	ratesStepError: answer({ verdict: READY }),
	/** An older version of the project: no step 33. */
	ratesNoStep: answer({ verdict: READY, serverRates: ratesWith({}, { locked: "noStep" }) }),
	/** The server is not installed. */
	ratesNoFile: answer({ verdict: READY, serverRates: { values: {}, canUndo: false, locked: "noFile" } }),
	/** A file somebody has spoiled by hand: a value that is no number, a key that is gone. */
	ratesOdd: answer({ verdict: READY, serverRates: ratesWith({ RateSp: "lots", ADENA: undefined, RateQuestReward: undefined }) }),
	pagesTaken: answer({ verdict: PLAYS, running: ALL, pages: pages("occupied", "AnotherProgram.exe") }),
	pagesOff: answer({ verdict: PLAYS, running: ALL, pages: pages("off") }),
	pagesSilent: answer({ verdict: PLAYS, running: ALL, pages: pages("silent") }),
	/** Windows opens no browser. */
	pagesRefused: answer({ verdict: PLAYS, running: ALL, pages: pages("open") }),
	neverStarted: answer({ verdict: READY, pages: pages("neverStarted"), report: { state: "noLogs", logs: false } }),
	/** The report fails after five seconds. */
	reportError: answer({ verdict: PLAYS, running: ALL }),
	playable: answer({
		components: STALE,
		verdict: { ...READY, world: "playable", remarks: ["botsStale", "llm"] },
		running: { chatModel: model("stopped", 8080, false), memoryModel: model("stopped", 8081, false) },
		llmSlots: null,
		llm: { ...LLM_ON, installed: false },
		setup: SETUP_NO_MODEL,
	}),
	blocked: answer({
		components: BLOCKED,
		verdict: {
			world: "blocked",
			ready: false,
			clientReady: false,
			blocking: ["core", "database", "bots"],
			remarks: ["geodataNone", "llm"],
			partsReady: 0,
		},
		running: {
			chatModel: model("stopped", 8080, false),
			memoryModel: model("stopped", 8081, false),
			database: { activity: "stopped", processes: [], ports: null, local: null },
		},
		report: { state: "noLogs", logs: false },
		llmSlots: null,
		llm: { ...LLM_ON, installed: false },
		setup: SETUP_NO_MODEL,
	}),
	databaseStopped: answer({
		verdict: { world: "databaseStopped" },
		running: { database: { activity: "stopped", processes: [], ports: null, local: null } },
	}),
	databaseUnknown: answer({
		verdict: { world: "databaseUnknown" },
		running: { database: { activity: "unknown", processes: [], ports: null, local: null } },
	}),
	/** The database of the game folder: its sleep is as it should be. */
	localAsleep: answer({ verdict: READY, components: LOCAL_GOOD, running: local("stopped") }),
	localRunning: answer({ verdict: PLAYS, components: LOCAL_GOOD, running: { ...ALL, ...local("running") } }),
	/** It stayed at work without the world: the button is on both screens. */
	localStuck: answer({ verdict: READY, components: LOCAL_GOOD, running: local("running", { stuck: true }) }),
	/** The button fails. */
	localStopError: answer({ verdict: READY, components: LOCAL_GOOD, running: local("running", { stuck: true }) }),
	localBusy: answer({ verdict: { world: "databaseBusy", tone: "quiet" }, components: LOCAL_GOOD, running: local("starting") }),
	/** The database of another game folder has the same port. */
	localOccupied: answer({
		verdict: { world: "databaseOccupied" },
		components: LOCAL_GOOD,
		running: local("occupied", { occupiedBy: "mariadbd.exe" }),
	}),
	/** The world works, its database does not. */
	localLost: answer({ verdict: { world: "databaseLost", tone: "error" }, components: LOCAL_GOOD, running: { ...ALL, ...local("stopped") } }),
	localCreating: answer({
		verdict: { world: "blocked", ready: false, blocking: ["database"], partsReady: 2 },
		components: withChanges({ database: { state: "missing", blocksLaunch: true, messages: [message("database.localCreating")] } }),
		running: local("stopped", { ready: false }),
	}),
	starting: STARTING,
	/** The first minute: nothing is ready, the 4B model answers first. */
	startingModels: answer({
		verdict: { world: "starting", tone: "quiet" },
		running: { ...LOADING, memoryModel: model("starting", 8081) },
	}),
	running: answer({
		components: STALE,
		verdict: { world: "running", tone: "ok", action: "play", remarks: ["botsStale", "llm"] },
		running: {
			...ALL,
			database: { activity: "running", processes: ["mariadbd.exe"], ports: [3306, 33060], local: null },
		},
	}),
	runningClean: answer({ verdict: { world: "running", tone: "ok", action: "play" }, running: ALL }),
	/** The world can be woken, "Play" cannot be pressed after it. */
	noClient: answer({ components: NO_CLIENT, verdict: { ...READY, clientReady: false } }),
	runningNoClient: answer({
		components: NO_CLIENT,
		verdict: { world: "running", tone: "ok", clientReady: false },
		running: ALL,
	}),
	stopping: answer({
		verdict: { world: "stopping", tone: "quiet" },
		running: { ...ALL, gameServer: service("stopping", 7777) },
	}),
	/** A step of the wizard or of a launcher that left no word of it; "updating" is the work of this one. */
	updatingElsewhere: answer({
		verdict: { world: "updating" },
		setup: { ...SETUP_READY, closed: "busy" },
		llmSlots: { ...TWO_SLOTS, locked: "updating" },
		serverRates: ratesWith({}, { locked: "updating" }),
	}),
	wakeFailed: answer({ verdict: { ...READY, wakeFailed: true }, running: MODELS }),
	wakeNoDatabase: answer({ verdict: { ...READY, wakeFailed: true }, startTrouble: { kind: "database", file: null } }),
	wakeNoFile: answer({ verdict: { ...READY, wakeFailed: true }, startTrouble: { kind: "file", file: "run\\game.bat" } }),
	gameStopped: answer({
		verdict: { world: "gameStopped", wakeFailed: true },
		running: { ...ALL, gameServer: service("stopped", 7777) },
	}),
	loginStopped: answer({
		verdict: { world: "loginStopped" },
		running: { ...ALL, loginServer: service("stopped", 2106) },
	}),
	noStartFile: answer({
		verdict: { world: "noStartFile", missingFiles: ["start_server.bat", "run\\login.bat", "run\\game.bat"] },
	}),
	/** No 8B model: start_llm.bat will not start it, so the core calls it switched off. */
	no8b: answer({
		verdict: { world: "running", tone: "ok", action: "play" },
		running: { ...ALL, memoryModel: model("stopped", 8081, false, true) },
	}),
	silent: answer({
		verdict: { world: "running", tone: "ok", action: "play" },
		running: {
			...ALL,
			chatModel: model("silent", 8080),
			memoryModel: { ...model("occupied", 8081), occupiedBy: "AnotherProgram.exe" },
		},
	}),
	/** The button answers with the words of Windows. */
	startError: async (command) => {
		if (command !== "project_state") {
			throw "Не удается найти указанный файл. (os error 2)";
		}
		return answer({ verdict: READY })(command);
	},
	occupied: answer({ verdict: { world: "occupied", occupied: OCCUPIED }, running: { gameServer: OCCUPIED } }),
	unknown: answer({
		verdict: { world: "unknown" },
		running: {
			gameServer: service("unknown", 7777),
			loginServer: service("unknown", 2106),
			chatModel: model("unknown", 8080),
			memoryModel: model("unknown", 8081),
		},
	}),
	noroot: answer({
		root: { state: "notFound", given: "C:\\Games\\Empty" },
		components: [],
		projectVersion: null,
		report: null,
		llmSlots: null,
		verdict: { world: "noRoot", tone: "error", ready: false, clientReady: false, partsReady: 0, partsTotal: 0 },
	}),
	error: () => Promise.reject(new Error("task 12 panicked with message \"demo\"")),
	checking: () => new Promise(() => {}),
};

/** A row of the demo settings: key, kind, tab, value in the file, unit, min, max, whole. The real table is in author_settings.rs. */
type DemoSetting = [string, Kind, Tab, string, Unit | null, number | null, number | null, boolean];

const INT = 2_147_483_647;
/** In the order of the server. */
const DEMO_SETTINGS: DemoSetting[] = [
	["LlmTimeoutSeconds", "number", "ai", "60", "seconds", 10, 600, true],
	["LifeTimeoutSeconds", "number", "ai", "1200", "seconds", 30, 1800, true],
	["StrategyMinutes", "number", "bots", "120", "minutes", 2, null, false],
	["ChronicleWeight", "number", "bots", "8", null, 1, null, true],
	["ChronicleMinutes", "number", "bots", "30", "minutes", 5, null, false],
	["AmbientTalkMinutes", "number", "bots", "6", "minutes", 0, null, false],
	["PkPerHour", "number", "bots", "0.4", "perHour", 0, 10, false],
	["PkPlayers", "choice", "bots", "any", null, null, null, false],
	["DuelPerHour", "number", "bots", "0.5", "perHour", 0, 20, false],
	["PvpPerHour", "number", "bots", "0.25", "perHour", 0, 20, false],
	["ProfessionFee1", "number", "server", "50000", "adena", 0, INT, true],
	["ProfessionFee2", "number", "server", "250000", "adena", 0, INT, true],
	["ProfessionFee3", "number", "server", "500000000", "adena", 0, INT, true],
	["BotProfessionFee1", "number", "bots", "50000", "adena", 0, INT, true],
	["BotProfessionFee2", "number", "bots", "250000", "adena", 0, INT, true],
	["BotProfessionFee3", "number", "bots", "25000000", "adena", 0, INT, true],
	["BotCraftFeePercent", "number", "bots", "100", "percent", 0, 100, true],
	["SupplyHoursMin", "number", "bots", "2", "hours", 0.5, 48, false],
	["SupplyHoursBase", "number", "bots", "4", "hours", 0.5, 48, false],
	["SupplyHoursMax", "number", "bots", "12", "hours", 0.5, 72, false],
	["SupplySharePercent", "number", "bots", "50", "percent", 0, 100, true],
	["PanelWidth", "number", "server", "950", "pixels", 620, 1880, true],
	["ClanCrests", "bool", "server", "true", null, null, null, false],
	["CursedAura", "bool", "server", "false", null, null, null, false],
	["ClanChatMinutes", "number", "bots", "18", "minutes", 0, null, false],
	["SiegeHour", "number", "server", "20", "hourOfDay", 0, 23, true],
	["ClanAnnounce", "bool", "server", "true", null, null, null, false],
	["OnlyWhenIdle", "bool", "ai", "true", null, null, null, false],
	["ChatLaneJobs", "text", "ai", "DEATH ANALYSIS, MEMORY", null, null, null, false],
	["ChatJobsPerMinute", "number", "ai", "3", "perMinute", 1, 20, true],
	["ChatJobQuietSeconds", "number", "ai", "60", "seconds", 0, 600, false],
	["ParallelJobs", "bool", "ai", "true", null, null, null, false],
	["TranslitToCyrillic", "bool", "ai", "True", null, null, null, false],
	["ChatTranslitToLatin", "bool", "ai", "True", null, null, null, false],
	["CompanionSwearing", "bool", "ai", "True", null, null, null, false],
	["BanterMinMinutes", "number", "ai", "3", "minutes", 0, 240, true],
	["BanterMaxMinutes", "number", "ai", "6", "minutes", 0, 240, true],
	["GoalRoads", "bool", "bots", "true", null, null, null, false],
	["ClassManager", "bool", "server", "true", null, null, null, false],
	["GmShop", "bool", "server", "true", null, null, null, false],
	["KarmaWashRate", "number", "server", "60", "times", 1, 1000, true],
	["KarmaDeathLossPercent", "number", "server", "75", "percent", 25, 100, true],
	["SignsAlwaysOpen", "bool", "server", "false", null, null, null, false],
	["SpoilDwarvesOnly", "bool", "server", "true", null, null, null, false],
	["HumanTargets", "bool", "bots", "true", null, null, null, false],
	["SignsDungeons", "bool", "server", "true", null, null, null, false],
	["Festival", "bool", "server", "true", null, null, null, false],
	["EpicsLevel80", "bool", "server", "true", null, null, null, false],
	["NpcBuffer", "bool", "server", "false", null, null, null, false],
	["Buffs2Hours", "bool", "server", "true", null, null, null, false],
	["HuntSearchRange", "number", "bots", "4500", "gameUnits", 1400, 6000, true],
	["MobChaseRange", "number", "server", "10000", "gameUnits", 1000, 50000, true],
	["HumanWalk", "bool", "bots", "true", null, null, null, false],
	["FastHunt", "bool", "bots", "true", null, null, null, false],
	["PartyPairs", "bool", "bots", "true", null, null, null, false],
	["ShowMobLevel", "bool", "server", "true", null, null, null, false],
	["ShowMobAggro", "bool", "server", "true", null, null, null, false],
	["MobDropInfo", "bool", "server", "true", null, null, null, false],
	["DebugLabs", "bool", "server", "true", null, null, null, false],
	["MixSpoilers", "number", "bots", "10", null, 0, 1000, true],
	["MixCrafters", "number", "bots", "5", null, 0, 1000, true],
	["MixNukers", "number", "bots", "20", null, 0, 1000, true],
	["MixArchers", "number", "bots", "12", null, 0, 1000, true],
	["MixFighters", "number", "bots", "11", null, 0, 1000, true],
	["MixBuffers", "number", "bots", "13", null, 0, 1000, true],
	["MixHealers", "number", "bots", "10", null, 0, 1000, true],
	["MixDaggers", "number", "bots", "7", null, 0, 1000, true],
	["MixTanks", "number", "bots", "7", null, 0, 1000, true],
	["MixSummoners", "number", "bots", "5", null, 0, 1000, true],
];

/** ?settings=: the state of the screen "Settings" beside the demo; without it the screen follows the pages of the demo. */
const SETTINGS_DEMOS = ["live", "asleep", "noFile", "foreign", "notServed", "off", "saving", "refused", "unknown", "strange", "own"] as const;
type SettingsDemo = (typeof SETTINGS_DEMOS)[number];

function switchOf(value: string | null): boolean | null {
	const plain = value?.trim().toLowerCase();
	return plain === "true" ? true : plain === "false" ? false : null;
}

function demoRow([key, kind, tab, value, unit, min, max, integer]: DemoSetting, values: Map<string, string | null>): Row {
	const now = values.has(key) ? values.get(key)! : value;
	return {
		key,
		known: true,
		kind,
		value: now,
		switch: kind === "bool" ? switchOf(now) : null,
		note: `The comment of life.ini above ${key}, in English.`,
		tab,
		choices: kind === "choice" ? ["never", "grudge", "any"] : [],
		bounds: min === null ? null : { min, max, integer, zero: key === "MobChaseRange" } satisfies Bounds,
		unit,
	};
}

const SCREEN_OF_PAGES: Record<Pages["state"], ScreenState> = {
	open: "live",
	asleep: "asleep",
	waking: "waking",
	off: "off",
	neverStarted: "noFile",
	occupied: "occupied",
	silent: "silent",
	unknown: "unknown",
};

/** What the server would write: a number with its point, a switch in small letters (AiConsole.problem, AiConsole.write). */
function demoWrite(kind: Kind, value: string): { stored: string } | { refused: string } {
	const plain = value.trim();
	if (kind === "number") {
		const number = Number(plain.replace(",", "."));
		return plain === "" || !Number.isFinite(number) || number < 0 ? { refused: "нужно число не меньше 0" } : { stored: plain.replace(",", ".") };
	}
	if (kind === "bool") {
		const lower = plain.toLowerCase();
		return lower === "true" || lower === "false" ? { stored: lower } : { refused: "нужно true или false" };
	}
	return { stored: plain };
}

function demoSettingsCore(asked: URLSearchParams, project: () => Promise<ProjectState>): SettingsCore {
	const mode: SettingsDemo | null = SETTINGS_DEMOS.find((one) => one === asked.get("settings")) ?? null;
	const values = new Map<string, string | null>();
	if (mode === "own") {
		values.set("GmShop", "maybe");
	}
	const valueOf = (key: string) => values.get(key) ?? DEMO_SETTINGS.find(([one]) => one === key)?.[3] ?? null;
	const world = demoWorld(asked, valueOf);
	const settings = async (): Promise<AuthorSettings> => {
		const now = await project();
		const fromPages: ScreenState = now.root.state === "notFound" ? "noRoot" : now.pages ? SCREEN_OF_PAGES[now.pages.state] : "unknown";
		const fixed: Partial<Record<SettingsDemo, ScreenState>> = { asleep: "asleep", noFile: "noFile", foreign: "foreign", notServed: "notServed", off: "off" };
		const state: ScreenState = mode === null ? fromPages : (fixed[mode] ?? "live");
		const file = state === "noFile" || state === "noRoot" ? new Map(DEMO_SETTINGS.map(([key]) => [key, null])) : values;
		const rows = state === "noRoot" ? [] : DEMO_SETTINGS.map((setting) => demoRow(setting, file));
		if (state === "foreign") {
			for (const row of rows) {
				row.value = row.kind === "number" ? "1" : row.value;
			}
		}
		// Fourteen keys of a newer project on a tab of its own: "Other".
		for (let index = 0; mode === "strange" && index < 14; index++) {
			rows.push({
				key: `MysteryKnob${index + 1}`,
				known: false,
				kind: "text",
				value: "on the server only",
				switch: null,
				note: "A key of a newer project: the launcher shows it by its name and the comment of the server.",
				tab: "other",
				choices: [],
				bounds: null,
				unit: null,
			});
		}
		return {
			state,
			editable: state === "live",
			port: 8787,
			occupiedBy: state === "occupied" ? "AnotherProgram.exe" : null,
			failure: state === "notServed" ? "http 404" : null,
			rows,
			parts: state === "live" ? world.parts() : null,
		};
	};
	const setSetting = async (key: string, value: string): Promise<SettingAnswer> => {
		await pause(mode === "saving" ? 4000 : 600);
		const before = await settings();
		const row = before.rows.find((one) => one.key === key);
		if (!before.editable || !row) {
			return { outcome: { kind: "closed" }, settings: before };
		}
		if (mode === "unknown") {
			return { outcome: { kind: "unknown" }, settings: before };
		}
		const answer = mode === "refused" ? { refused: "одна строка до 200 знаков" } : demoWrite(row.kind, value);
		if ("refused" in answer) {
			return { outcome: { kind: "refused", text: answer.refused }, settings: before };
		}
		values.set(key, answer.stored);
		return { outcome: { kind: "saved" }, settings: await settings() };
	};
	const worldAction: SettingsCore["worldAction"] = async (action) => {
		return (await settings()).editable ? world.act(action) : { outcome: { kind: "closed" }, warning: null, data: null };
	};
	return { settings, setSetting, worldAction };
}

export interface Demo {
	core: Core;
	badge: string;
	closeQuestion: boolean;
}

const WORKS: Partial<Record<Command, "install" | "llm" | "client" | "voice" | "update">> = { install_server: "install", install_llm: "llm", install_client: "client", install_voice: "voice", update_project: "update", switch_channel: "update" };

const pause = (ms: number) => new Promise((done) => setTimeout(done, ms));

/** The buttons work here too: the world wakes and stays so, the memory of the server, the slots and the rates change, the world falls asleep and restarts, the report "takes" five
 * seconds. */
export function demoFromAddress(): Demo | undefined {
	const asked = new URLSearchParams(location.search);
	const name = asked.get("demo") ?? "";
	let current = DEMOS[name];
	if (!current) {
		return undefined;
	}
	const state: Core["state"] = async (command, args) => {
		const now = await current!(command);
		const memory = now.serverMemory;
		if (command === "open_page" && name === "pagesRefused") {
			throw new Error("os error 1155");
		}
		if (command === "wake_world") {
			if (now.memory?.short && !args?.anyway) {
				return { ...now, memoryQuestion: { ...now.memory, programs: name === "shortageQuiet" ? [] : PROGRAMS } };
			}
			current = STARTING;
			return current(command);
		}
		if ((command === "set_server_memory" || command === "undo_server_memory") && memory) {
			await pause(1500);
			if (name === "stepError" || name === "stepTimeout" || name === "stepForbidden") {
				return { ...now, stepFailure: STEP_FAILURES[name] };
			}
			const undo = command === "undo_server_memory";
			const gb = undo ? 4 : (memory.variants[args?.variant as number]?.gb ?? 4);
			const population = now.population && { ...now.population, most: botsAt(gb) };
			const changed = { ...now, population, serverMemory: { ...memory, limit: limitOf(gb), canUndo: !undo } };
			current = async () => changed;
			return changed;
		}
		if (command === "set_llm_slots" && now.llmSlots) {
			await pause(1500);
			if (name === "slotsStepError") {
				return { ...now, stepFailure: SLOTS_FAILURE };
			}
			const slots = args?.slots === 1 ? 1 : 2;
			// The file is newer than the log of the start that fell now: its number is not tried yet.
			const short = now.llmSlots.outOfMemory ? { outOfMemory: true, changedSince: true } : {};
			const changed = { ...now, llmSlots: llmSlots({ kind: "slots", slots }, now.llmSlots.running, short) };
			current = async () => changed;
			return changed;
		}
		if ((command === "set_server_rates" || command === "undo_server_rates") && now.serverRates) {
			await pause(1500);
			if (name === "ratesStepError") {
				return { ...now, stepFailure: RATES_FAILURE };
			}
			const undo = command === "undo_server_rates";
			const values = undo ? PROJECT_RATES.values : { ...now.serverRates.values, ...(args?.values as RateValues) };
			const changed = { ...now, serverRates: { ...now.serverRates, values, canUndo: !undo } };
			current = async () => changed;
			return changed;
		}
		const answers: Partial<Record<Command, () => Loader>> = {
			sleep_world: () => countsDown("stop", args?.close === true),
			restart_world: () => countsDown("restart", false),
			cancel_world_stop: () => sleeping("running", { outcome: { kind: "cancelled" } }),
			answer_stuck: () => (args?.force ? endsByForce() : async () => ({ ...now, sleep: now.sleep && { ...now.sleep, question: null } })),
			keep_launcher_open: () => {
				const before = current!;
				return async (asked) => before(asked).then((then) => ({ ...then, sleep: then.sleep && { ...then.sleep, closing: false } }));
			},
		};
		const next = answers[command]?.();
		if (next) {
			await pause(300);
			current = next;
			return next(command);
		}
		if (command === "use_llm" && now.llm) {
			await pause(1500);
			if (name === "llmStepError") {
				return { ...now, stepFailure: LLM_SWITCH_FAILURE };
			}
			const on = args?.on === true;
			const { chatModel } = now.running;
			const changed = { ...now, llm: { ...now.llm, on }, running: { ...now.running, chatModel: { ...chatModel, switchedOff: !on && chatModel.activity === "stopped" } } };
			current = async () => changed;
			return changed;
		}
		const stopped = await demoModels(command, name, now);
		if (stopped) {
			current = async () => stopped;
			return stopped;
		}
		const game = (await demoClient(command, name, now)) ?? (await demoVoice(command, args, name, now)) ?? demoPopulation(command, args, now);
		if (game) {
			current = game.next;
			return { ...(await current(command)), stepFailure: game.failure };
		}
		const kind = WORKS[command];
		if (kind) {
			await pause(300);
			const to = command === "switch_channel" && now.setup?.folder.kind === "git" ? { ...now, setup: { ...now.setup, folder: { ...now.setup.folder, branch: String(args?.channel) } } } : now;
			const work = demoWork(kind, args?.sleep === true, which((one) => args?.[one] === true), to, [], (args?.population as Waves | null) ?? null);
			current = async () => work();
			return work();
		}
		if (command === "repair_server") {
			await pause(300);
			const work = demoRepair(args?.work as RepairWork, now);
			current = async () => work();
			return work();
		}
		if (command === "stop_database") {
			await pause(3000);
			if (name === "localStopError") {
				return { ...now, stepFailure: DATABASE_FAILURE };
			}
			const changed = { ...now, running: { ...now.running, ...local("stopped") } };
			current = async () => changed;
			return changed;
		}
		return now;
	};
	const report: Core["report"] = async () => {
		await pause(5000);
		return name === "reportError" ? { kind: "failed", details: "exit code 1" } : null;
	};
	const project = () => current!("project_state");
	const gitHub = demoGitHub(asked);
	const { ofTrials, ...launcher } = demoLauncher(asked);
	const checkUpdate: Core["checkUpdate"] = async () => {
		await pause(1200);
		return gitHub(ofTrials(await project()));
	};
	// &channels=newer, older, latest, noBranch, unknown, noAnswer, refused, noCurl.
	const checkChannels: Core["checkChannels"] = async () => {
		await pause(1200);
		return ofArchive(asked.get("channels"));
	};
	const shown: Core["state"] = async (command, args) => ofTrials(await state(command, args));
	// &links=broken - the browser does not open.
	const openLink: Core["openLink"] = async () => {
		if (asked.get("links") === "broken") {
			throw new Error("os error 1155");
		}
	};
	return { core: { state: shown, report, checkUpdate, checkChannels, openLink, ...launcher, ...demoSettingsCore(asked, project) }, badge: BADGE, closeQuestion: asked.has("question") };
}

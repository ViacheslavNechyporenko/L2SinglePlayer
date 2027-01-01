// Invented states of the game itself for demo.ts (development only): ?demo=clientNoneWorld, &screen=setup or &screen=diagnostics. The
// buttons work too: the folder is "shown" in two seconds, Windows "asks" for three.
import { comes } from "./aside";
import type { ClientView, Entry, FolderWork } from "./client";
import { ASLEEP, AWAKE, BARE, beside, FRESH, GAME_OFFER, IN_PLACE, INSTALLED, job, LLM_FAILURE, SETUP_NO_MODEL, SETUP_READY, stages, STRONG, type SetupDemo, WITHOUT_MODEL } from "./demoSetup";
import type { Command, Component, JobEnd, Message, ProjectState, Setup, StepFailure, Verdict } from "./project";

const MB = 2 ** 20;
const PATH = "D:\\Игры\\Lineage 2";
const ALL_FIXES: ClientView["fixes"] = [{ id: "temple", put: true }, { id: "board", put: true }, { id: "chat", put: true }];

export const GAME_HERE: ClientView = { place: "here", entry: { kind: "open" }, locked: null, free: 214_000_000_000, fixes: ALL_FIXES, work: null, failure: null };
export const NO_GAME: ClientView = { ...GAME_HERE, place: "none", entry: { kind: "closed" }, fixes: [] };
export const CLOSED_GAME: ClientView = { ...GAME_HERE, entry: { kind: "closed" } };
const OWN: ClientView = { ...GAME_HERE, place: "own", path: PATH };
const withEntry = (entry: Entry): ClientView => ({ ...GAME_HERE, entry });

/** The part "Client" of "Diagnostics" for this game. */
export function clientPart({ place, ...game }: ClientView, fix: Component["fix"]): Partial<Component> {
	const path = { path: "path" in game ? game.path : "" };
	const said = (key: string, args: Message["args"] = {}): Message => ({ key, args });
	const entry = game.entry.kind === "open" ? [] : [said("client.noHosts")];
	if (game.work) {
		return { fix, state: "installing", messages: [said("installing")] };
	}
	switch (place) {
		case "none":
			return { fix, state: "missing", messages: [said("client.none")] };
		case "lost":
			return { fix, state: "missing", messages: [said("client.lost", path)] };
		case "own":
			return { fix, state: entry.length > 0 ? "attention" : "ok", messages: [said("client.own", path), ...entry] };
		case "here":
			return { fix, state: entry.length > 0 ? "attention" : "ok", messages: entry.length > 0 ? entry : [said("client.ok")] };
	}
}

const WITH_OFFER: Setup = { ...SETUP_READY, install: { ...IN_PLACE, client: GAME_OFFER } };
/** The server is in place, the game is not here. */
const NO_PLAY: Partial<Verdict> = { ...ASLEEP, clientReady: false };
const NO_PLAY_NOW: Partial<Verdict> = { ...AWAKE, action: null, clientReady: false };

const DRIVE: StepFailure = {
	kind: "failed",
	details:
		"SETUP 37 FAILED: Google Drive did not give the file client.zip: it answered with a page. Most likely its limit of downloads a day is used up. Run this step again later (what is downloaded stays), or download the file in a browser from https://drive.google.com/file/d/1ar-RXRWwuBLjwFNstdfhooSIVt57WYr6/view, save it as client.zip in the project folder and run this step again.",
};
const GEO_DRIVE: StepFailure = {
	kind: "failed",
	details:
		"SETUP 36 FAILED: Google Drive did not give the file geodata_src.rar: it answered with a page. Most likely its limit of downloads a day is used up. Run this step again later (what is downloaded stays), or download the file in a browser from https://drive.google.com/file/d/12D59GX2z7BvaEJcSuGo0UPlejv6ngam3/view, save it as geodata_src\\geodata_src.rar and run this step again.",
};
const NOT_A_GAME: StepFailure = {
	kind: "failed",
	details: "SETUP 37 FAILED: there is no game in the folder D:\\Фото (system\\l2.exe was not found). Nothing was changed.",
};

const ended = (kind: JobEnd["kind"], result: JobEnd["result"], views: JobEnd["stages"], also: JobEnd["also"] = []): JobEnd => ({ kind, result, also, population: null, stages: views, seconds: 812 });
/** The download of the game beside the world. */
const loads = { ...beside("client", 44.1, 44.1, 291, stages(["client", "running", 291])), now: { phase: "clientDownload", bytes: 2_210 * MB, total: GAME_OFFER.bytes, slow: false } as const };

export const CLIENT_DEMOS: Record<string, SetupDemo> = {
	/** With the server: the tick is there in ?demo=installFresh; here the disk has no room for the game. */
	clientNoRoom: { setup: { ...SETUP_READY, install: FRESH }, verdict: BARE, parts: "none", client: { ...NO_GAME, free: 14_300_000_000 } },
	/** The world sleeps, and works; the disk is full. */
	clientNone: { setup: WITH_OFFER, verdict: NO_PLAY },
	clientNoneWorld: { setup: { ...WITH_OFFER, needsSleep: true }, verdict: NO_PLAY_NOW, parts: "works" },
	clientNoneShort: { setup: WITH_OFFER, verdict: NO_PLAY_NOW, parts: "works", client: { ...NO_GAME, free: 9_270_000_000 } },
	/** An older version of the project: the game is left to the wizard. */
	clientNoStep: { setup: SETUP_READY, verdict: NO_PLAY, client: { ...NO_GAME, locked: "noStep" } },
	/** "Show the folder" of this one is refused by the step. */
	clientOwnRefused: { setup: WITH_OFFER, verdict: NO_PLAY },
	clientLoads: { setup: { ...WITH_OFFER, closed: "busy", job: loads }, verdict: NO_PLAY },
	clientLoadsWorld: { setup: { ...WITH_OFFER, closed: "busy", job: loads }, verdict: NO_PLAY_NOW, parts: "works" },
	/** After the installation of the server: the model comes, the game waits for it. */
	clientWaits: {
		setup: { ...SETUP_NO_MODEL, install: { ...IN_PLACE, llm: STRONG, client: GAME_OFFER }, closed: "busy", job: beside("install", 61.3, 50.8, 762, [...INSTALLED, ...stages(["llm", "running", 237], ["client", "waiting", null])]) },
		verdict: { ...WITHOUT_MODEL, clientReady: false },
	},
	/** The very beginning: Windows asks while the server is downloaded. */
	clientAsking: {
		setup: {
			...SETUP_READY,
			install: FRESH,
			closed: "busy",
			job: job("install", 0.6, 4, { phase: "java", bytes: 3 * MB }, stages(["core", "running", 4], ["database", "waiting", null], ["schema", "waiting", null], ["bots", "waiting", null], ["geodataGet", "waiting", null], ["client", "waiting", null])),
		},
		verdict: { ...BARE, world: "installing", tone: "quiet", action: null },
		parts: "none",
		client: { ...NO_GAME, entry: { kind: "asking" }, locked: "updating" },
	},
	clientClosed: { setup: SETUP_READY, verdict: NO_PLAY_NOW, parts: "works", client: withEntry({ kind: "closed" }) },
	clientRefused: { setup: SETUP_READY, verdict: NO_PLAY_NOW, parts: "works", client: withEntry({ kind: "refused" }) },
	clientEntryFailed: { setup: SETUP_READY, verdict: NO_PLAY, client: withEntry({ kind: "failed", failure: { kind: "failed", details: "SETUP 03 FAILED: the file is held by another program." } }) },
	clientEntrySlow: { setup: SETUP_READY, verdict: NO_PLAY, client: withEntry({ kind: "slow" }) },
	clientHere: { setup: SETUP_READY, verdict: ASLEEP, client: { ...GAME_HERE, fixes: [{ id: "temple", put: true }, { id: "board", put: true }, { id: "chat", put: false }] } },
	clientOwn: { setup: SETUP_READY, verdict: ASLEEP, client: OWN },
	clientOwnOpen: { setup: SETUP_READY, verdict: AWAKE, parts: "works", client: { ...OWN, locked: "gameOpen" } },
	clientLost: { setup: SETUP_READY, verdict: NO_PLAY, client: { ...OWN, place: "lost", fixes: [] } },
	/** Step 37 in the folder of the player, for this launcher. */
	clientTaking: { setup: { ...WITH_OFFER, closed: "ownFolder" }, verdict: NO_PLAY, client: { ...NO_GAME, locked: "loading", work: "taking" } },
	clientReturning: { setup: { ...SETUP_READY, closed: "ownFolder" }, verdict: NO_PLAY_NOW, parts: "works", client: { ...OWN, locked: "loading", fixes: [], work: "returning" } },
	/** Step 37 of the wizard, or of a launcher that left no word of it. */
	clientElsewhere: { setup: { ...WITH_OFFER, closed: "clientElsewhere" }, verdict: NO_PLAY, client: { ...NO_GAME, locked: "loading" } },
	clientFailed: { setup: { ...WITH_OFFER, last: ended("install", { kind: "failed", stage: "client", failure: DRIVE }, [...INSTALLED, ...stages(["llm", "done", 451], ["client", "failed", 12])]) }, verdict: NO_PLAY },
	/** The model fell, and the game came all the same; then neither. */
	clientCame: { setup: { ...SETUP_NO_MODEL, last: ended("install", { kind: "failed", stage: "llm", failure: LLM_FAILURE }, [...INSTALLED, ...stages(["llm", "failed", 214], ["client", "done", 655])]) }, verdict: WITHOUT_MODEL },
	clientBothFailed: {
		setup: {
			...SETUP_NO_MODEL,
			install: { ...IN_PLACE, llm: STRONG, client: GAME_OFFER },
			last: ended("install", { kind: "failed", stage: "llm", failure: LLM_FAILURE }, [...INSTALLED, ...stages(["llm", "failed", 214], ["client", "failed", 12])], [{ stage: "client", failure: DRIVE }]),
		},
		verdict: { ...WITHOUT_MODEL, clientReady: false },
	},
	clientInterrupted: { setup: { ...WITH_OFFER, last: ended("client", { kind: "broken", stage: "client" }, stages(["client", "waiting", null])) }, verdict: NO_PLAY },
	clientDone: { setup: { ...SETUP_READY, last: ended("client", { kind: "done", changed: false }, stages(["client", "done", 655])) }, verdict: ASLEEP },
	/** The terrain map from the network. */
	geodataDrive: {
		setup: {
			...SETUP_READY,
			install: { ...FRESH, stages: ["geodataGet"], seconds: 39, needed: 832_900_831 },
			last: ended("install", { kind: "failed", stage: "geodataGet", failure: GEO_DRIVE }, stages(["core", "done", 171], ["database", "done", 74], ["schema", "done", 149], ["bots", "done", 118], ["geodataGet", "failed", 9], ["llm", "waiting", null], ["client", "waiting", null])),
		},
		verdict: { ...WITHOUT_MODEL, clientReady: false, remarks: ["geodataNone", "llm"] },
	},
};

/** The game of a demo of the setup: not here while it is offered. */
export function gameOf({ setup: { job, closed, install }, verdict, client }: SetupDemo): ClientView {
	const locked = job && !job.background ? "updating" : comes(job, "client") || closed === "clientElsewhere" ? "loading" : null;
	const game: ClientView = install.client ? NO_GAME : verdict.clientReady === false ? CLOSED_GAME : GAME_HERE;
	return { ...game, locked, ...client } as ClientView;
}

type Loader = (command: Command) => Promise<ProjectState>;

const pause = (ms: number) => new Promise((done) => setTimeout(done, ms));

/** `client` in the state, and "Play" after it. */
function withClient(state: ProjectState, client: ClientView): ProjectState {
	const { verdict, setup, components } = state;
	const clientReady = client.entry.kind === "open" && !client.work && (client.place === "own" || client.place === "here");
	return {
		...state,
		client,
		verdict: { ...verdict, clientReady, action: verdict.world === "running" ? (clientReady ? "play" : null) : verdict.action },
		components: components.map((one) => (one.id === "client" ? { ...one, ...clientPart(client, { kind: "client" }) } : one)),
		setup: setup && { ...setup, closed: client.work ? "ownFolder" : setup.closed === "ownFolder" ? null : setup.closed, install: { ...setup.install, client: client.place === "none" ? GAME_OFFER : null } },
	};
}

/** Windows asks for three seconds, and the player says "yes". */
function asked(state: ProjectState, client: ClientView): Loader {
	const until = Date.now() + 3000;
	return async () => withClient(state, { ...client, entry: { kind: Date.now() < until ? "asking" : "open" } });
}

/** The step works in his folder for this long, in milliseconds, and then `after` is seen. */
function worked(state: ProjectState, work: FolderWork, after: () => Loader, length = 6000): Loader {
	const until = Date.now() + length;
	const goes = withClient(state, { ...state.client!, locked: "loading", fixes: [], failure: null, work });
	let next: Loader | null = null;
	return async (command) => (Date.now() < until ? goes : (next ??= after())(command));
}

/** What a button about the game brings; null - the command is not about it. */
export async function demoClient(command: Command, name: string, now: ProjectState): Promise<{ next: Loader; failure: StepFailure | null } | null> {
	const { client } = now;
	if (!client) {
		return null;
	}
	switch (command) {
		case "use_own_client":
			await pause(2000);
			return {
				next: worked(now, "taking", () =>
					name === "clientOwnRefused" ? async () => withClient(now, { ...client, failure: NOT_A_GAME }) : asked(now, { ...OWN, free: client.free }),
				),
				failure: null,
			};
		case "forget_client":
			return { next: worked(now, "returning", () => async () => withClient(now, { ...NO_GAME, free: client.free, entry: client.entry })), failure: null };
		case "allow_entry":
			return { next: asked(now, client), failure: null };
		default:
			return null;
	}
}

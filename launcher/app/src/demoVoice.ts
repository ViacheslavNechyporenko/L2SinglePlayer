// Invented states of the voice, of the administrator and of a download that is stopped, for demo.ts (development only):
// ?demo=voiceNone | voicePartial | voiceNoStep | voiceLoads | voiceElsewhere | voiceFailed | voiceOff | voiceAsleep | voiceAsking |
// voiceRefused | voiceNotStarted | voiceWorks | adminUnknown | adminEmpty | adminList | adminNames | adminOnline | adminOdd | loadsStop | loadsPlace |
// loadsStopping | loadsStopped | loadsStuck | loadsFresh; &question=1 - the question before the window closes. The buttons work too.
import type { AdminView, Character } from "./admins";
import { asideNow, elsewhere, isAside, named, notCome } from "./aside";
import { AWAKE, ASLEEP, beside, FRESH, GAME_OFFER, IN_PLACE, SETUP_READY, stages, STRONG, VOICE_OFFER, WITHOUT_MODEL, type SetupDemo } from "./demoSetup";
import type { Command, JobEnd, ProjectState, StepFailure } from "./project";
import type { VoiceView } from "./voice";

const MB = 2 ** 20;
const HERE: VoiceView = { engines: "ready", helper: { kind: "off" }, locked: null, guide: true };
const NOBODY: AdminView = { known: "unknown", list: null, work: null, failure: null, done: null, locked: null };
const PEOPLE: Character[] = [
	{ name: "Kain", level: 40, admin: true, online: false, banned: false },
	{ name: "Aelis", level: 23, admin: false, online: true, banned: false },
	{ name: "Bramblewood", level: 7, admin: false, online: false, banned: false },
	{ name: "OldFriend", level: 61, admin: false, online: false, banned: true },
];
const step38 = (why: string): StepFailure => ({ kind: "failed", details: `SETUP 38 FAILED: ${why}` });
const NO_VOICE: SetupDemo["setup"] = { ...SETUP_READY, install: { ...IN_PLACE, voice: VOICE_OFFER } };
const VOICE_FAILURE: StepFailure = { kind: "failed", details: "SETUP 25 FAILED: no source gave whisper-server.zip: curl exit 28 - run 25_voice.bat again (an interrupted download resumes)" };
const LOADS = { ...beside("voice", 37.4, 37.4, 48, stages(["voice", "running", 48])), now: { phase: "voiceEngine", bytes: 214 * MB, total: 520 * MB, slow: false } as const };
/** The model comes, the game and the voice wait for it. */
const THREE = beside("llm", 21.3, 50.8, 237, stages(["llm", "running", 237], ["client", "waiting", null], ["voice", "waiting", null]));
const ALL_LEFT = { ...IN_PLACE, llm: STRONG, client: GAME_OFFER, voice: VOICE_OFFER };
const THREE_COME: SetupDemo = { setup: { ...SETUP_READY, install: ALL_LEFT, closed: "busy", job: THREE }, verdict: { ...WITHOUT_MODEL, clientReady: false } };
const STOPPED: JobEnd = { kind: "llm", result: { kind: "stopped", stage: "llm" }, also: [], population: null, stages: stages(["llm", "waiting", null], ["client", "waiting", null], ["voice", "waiting", null]), seconds: 241 };

const awake = (voice: Partial<VoiceView>, setup = SETUP_READY): SetupDemo => ({ setup, verdict: AWAKE, parts: "works", voice: { locked: null, ...voice } });
const admin = (admins: Partial<AdminView>): SetupDemo => ({ setup: SETUP_READY, verdict: ASLEEP, admins });

export const VOICE_DEMOS: Record<string, SetupDemo> = {
	voiceNone: awake({}, NO_VOICE),
	voicePartial: awake({ engines: "partial" }, NO_VOICE),
	/** An older version of the project: the voice is left to the wizard. */
	voiceNoStep: awake({ engines: "none" }),
	voiceLoads: awake({}, { ...NO_VOICE, closed: "busy", job: LOADS }),
	voiceElsewhere: awake({}, { ...NO_VOICE, closed: "voiceElsewhere" }),
	voiceFailed: awake({ engines: "partial" }, { ...NO_VOICE, last: { kind: "voice", result: { kind: "failed", stage: "voice", failure: VOICE_FAILURE }, also: [], population: null, stages: stages(["voice", "failed", 63]), seconds: 63 } }),
	voiceOff: awake({}),
	voiceAsleep: { setup: SETUP_READY, verdict: ASLEEP, voice: { locked: "asleep" } },
	voiceAsking: awake({ helper: { kind: "asking" } }),
	voiceRefused: awake({ helper: { kind: "refused" } }),
	voiceNotStarted: awake({ helper: { kind: "failed", failure: { kind: "timedOut", details: "The voice helper has not taken its lock in 120 seconds." } } }),
	voiceWorks: awake({ helper: { kind: "works" }, guide: false }),
	adminUnknown: admin({}),
	adminEmpty: admin({ known: "no", list: [] }),
	adminList: admin({ known: "yes", list: PEOPLE }),
	/** The rights of these two are not changed from here. */
	adminNames: admin({ known: "yes", list: [{ name: "Ведьмак", level: 52, admin: true, online: false, banned: false }, { name: "Dark_Elf", level: 12, admin: false, online: false, banned: false }, ...PEOPLE] }),
	/** "Give" and "Take" are refused: the character is in the game. */
	adminOnline: admin({ known: "yes", list: PEOPLE, failure: step38("the character is in the game: Aelis") }),
	/** The launcher has no words of its own for this. */
	adminOdd: admin({ failure: step38("something nobody has thought of") }),
	/** With the server: all three ticks. */
	loadsFresh: { setup: { ...SETUP_READY, install: FRESH }, verdict: { ...WITHOUT_MODEL, world: "blocked", ready: false, clientReady: false, action: "install", blocking: ["core", "database", "bots"] }, parts: "none" },
	loadsStop: THREE_COME,
	/** What is downloaded is being put in its place: it cannot be stopped now. */
	loadsPlace: {
		...THREE_COME,
		setup: { ...THREE_COME.setup, install: { ...ALL_LEFT, llm: null }, job: { ...beside("llm", 71.2, 88.6, 1_104, stages(["llm", "done", 451], ["client", "running", 653], ["voice", "waiting", null])), now: { phase: "clientPlace", bytes: null, total: null, slow: false }, canStop: false } },
		verdict: { ...ASLEEP, clientReady: false },
	},
	loadsStopping: { ...THREE_COME, setup: { ...THREE_COME.setup, job: { ...THREE, canStop: false, stopping: true } } },
	loadsStopped: { ...THREE_COME, setup: { ...SETUP_READY, install: ALL_LEFT, last: STOPPED } },
	/** "Stop" comes to nothing. */
	loadsStuck: THREE_COME,
};

/** The voice of a demo of the setup: not here while it is offered. */
export function voiceOf({ setup, voice }: Pick<SetupDemo, "setup" | "voice">): VoiceView {
	const loading = asideNow(setup)?.stage === "voice" || elsewhere(setup) === "voice";
	const locked = setup.job && !setup.job.background ? "updating" : loading ? "loading" : setup.install.voice ? "notReady" : null;
	return { ...HERE, engines: setup.install.voice ? "none" : "ready", locked, ...voice, ...(loading && { locked: "loading" }) };
}

/** null - there is no server yet. */
export function adminsOf({ parts, admins, setup }: Pick<SetupDemo, "parts" | "admins" | "setup">): AdminView | null {
	return parts === "none" ? null : { ...NOBODY, locked: setup.job && !setup.job.background ? "updating" : null, ...admins };
}

type Loader = (command: Command) => Promise<ProjectState>;
type Next = { next: Loader; failure: StepFailure | null };

/** `goes` for this long, in milliseconds, then `after`. */
function later(goes: ProjectState, after: ProjectState, length: number): Next {
	const until = Date.now() + length;
	return { next: async () => (Date.now() < until ? goes : after), failure: null };
}

function stopped(now: ProjectState, name: string): Next {
	const setup = now.setup!;
	const job = setup.job!;
	const views = job.stages.map((one) => (one.state === "running" ? { ...one, state: "waiting" as const, seconds: null } : one));
	const running = job.stages.find(({ id, state }) => isAside(id) && state === "running")?.id ?? "llm";
	const result = { kind: "stopped", stage: running } as const;
	const stage = named(notCome({ kind: job.kind, result, stages: views }))[0] ?? running;
	const last: JobEnd = { kind: job.kind, result: { kind: "stopped", stage }, also: [], population: null, stages: views, seconds: job.seconds };
	const goes = { ...now, setup: { ...setup, job: { ...job, canStop: false, stopping: true, stopFailed: null } } };
	const stuck = { ...now, setup: { ...setup, job: { ...job, stopFailed: { kind: "timedOut", details: "The download programs have not gone in 10 seconds." } as const } } };
	return later(goes, name === "loadsStuck" ? stuck : { ...now, setup: { ...setup, job: null, closed: null, last } }, 1500);
}

/** What a button about the voice, the administrator or a download brings; null - the command is not about them. */
export async function demoVoice(command: Command, args: Record<string, unknown> | undefined, name: string, now: ProjectState): Promise<Next | null> {
	const { voice, admins, setup } = now;
	if (command === "stop_loading" && setup?.job) {
		return stopped(now, name);
	}
	if (command === "start_voice" && voice) {
		return later({ ...now, voice: { ...voice, helper: { kind: "asking" } } }, { ...now, voice: { ...voice, helper: { kind: name === "voiceRefused" ? "refused" : "works" } } }, 3000);
	}
	if (command === "list_characters" && admins) {
		const over = { ...admins, failure: null, done: null };
		const list = name === "adminEmpty" ? [] : (admins.list ?? PEOPLE);
		return later({ ...now, admins: { ...over, work: { kind: "list" } } }, { ...now, admins: { ...over, known: list.some((one) => one.admin) ? "yes" : "no", list } }, 1500);
	}
	if ((command === "give_rights" || command === "take_rights") && admins) {
		const kind = command === "give_rights" ? "give" : "take";
		const who = String(args?.name);
		const one = admins.list?.find((character) => character.name === who);
		const over = { ...admins, failure: null, done: null };
		const list = (admins.list ?? []).map((character) => (character === one ? { ...character, admin: kind === "give" } : character));
		const after: AdminView = one?.online || name === "adminOnline" ? { ...over, failure: step38(`the character is in the game: ${who}`) } : { ...over, list, known: list.some(({ admin: has }) => has) ? "yes" : "no", done: { kind, name: who } };
		return later({ ...now, admins: { ...over, work: { kind, name: who } } }, { ...now, admins: after }, 1500);
	}
	return null;
}

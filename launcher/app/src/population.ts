// The bots that settle the world: how many, how fast, what comes out of it, what is ordered and why it was refused. The order is written by
// step 39 and taken by the server (ADR-2015); the core checks only the bounds of the numbers, the paces and the time are counted here.
// No DOM and no React here: tests\population.test.ts runs it.
import { elsewhere } from "./aside";
import type { WordKey } from "./i18n";
import type { Busy, JobEnd, Order, ProjectState, Setup, StageId, StepFailure, Variant } from "./project";
import type { Line } from "./sleep";

/** What is ordered: bots - all of them in the world, with those that are there already; first - at once when the player enters, wave - the most
 * in one wave, pause - minutes between two. */
export interface Waves {
	bots: number;
	first: number;
	wave: number;
	pause: number;
}

/** src-tauri\src\population*.rs */
export interface PopulationView {
	state:
		/** No bots: the order can be made. The world may never have worked yet. */
		| { kind: "empty" }
		/** A world of before this version: nobody has counted its bots. It has to work once. */
		| { kind: "unknown" }
		/** The world works, but its server is of an older build and does not read the orders. */
		| { kind: "oldBuild" }
		/** Placed, and the server has not read it yet. */
		| { kind: "ordered"; order: Waves; /** Bots of an order before it still come: a cancel would stop them. */ goes: boolean }
		/** Read; waits for the first live player. */
		| { kind: "waiting"; order: Waves }
		/** created of all - with the bots that were there before; end - unix time in milliseconds; ours - ordered from here; false - by the
		 * administrator in the game. */
		| { kind: "goes"; created: number; all: number; end: number; ours: boolean }
		/** The stop or the cancel is placed and not read yet. */
		| { kind: "stopping" }
		| { kind: "settled"; bots: number };
	/** The server takes orders over the bots that are there, too. */
	adds: boolean;
	/** The bots of the world, as last counted. */
	there: number;
	/** An order is for more bots than this: than there are, or than the order that is being carried out brings. */
	above: number;
	/** Why the server did not take the last order made here. */
	refused: "format" | "numbers" | "bots" | "late" | "gm" | null;
	/** About how many bots the memory of the server carries; null - not known. */
	most: number | null;
	work: "order" | "cancel" | null;
	/** details - the words of step 39. */
	failure: StepFailure | null;
	/** noStep - this version of the project cannot do it: nothing is said of it. */
	locked: "noStep" | "notInstalled" | "updating" | null;
}

/** The numbers of bots that are offered. Those the memory of the server does not carry are shown closed. */
export const BOTS: readonly number[] = [30, 60, 100, 150, 200, 300, 500];
const USUAL_BOTS = 60;
/** So many are offered at the most while nobody knows the memory: a new server carries them. */
export const UNKNOWN_MOST = 150;

export const PACES = ["fast", "usual", "smooth", "own"] as const;
export type Pace = (typeof PACES)[number];

type Numbers = readonly [first: number, wave: number, pause: number];
const TABLE: readonly { bots: number; fast: Numbers; usual: Numbers; smooth: Numbers }[] = [
	{ bots: 30, fast: [30, 5, 2], usual: [15, 3, 15], smooth: [5, 2, 15] },
	{ bots: 60, fast: [30, 8, 4], usual: [15, 4, 7], smooth: [5, 3, 9] },
	{ bots: 100, fast: [30, 12, 3], usual: [15, 6, 5], smooth: [5, 3, 5] },
	{ bots: 150, fast: [30, 20, 3], usual: [15, 8, 4], smooth: [5, 4, 4] },
	{ bots: 200, fast: [30, 20, 2], usual: [15, 8, 3], smooth: [5, 4, 3] },
	{ bots: 300, fast: [30, 20, 2], usual: [15, 12, 3], smooth: [5, 4, 2] },
	{ bots: 500, fast: [50, 20, 2], usual: [15, 20, 3], smooth: [5, 10, 3] },
];

export const FIELDS = ["first", "wave", "pause"] as const;
export type Field = (typeof FIELDS)[number];
/** The same bounds are in step 39 and in the server. Nobody at once is a choice too. */
export const LIMITS: Record<Field, { min: number; max: number }> = {
	first: { min: 0, max: 50 },
	wave: { min: 1, max: 20 },
	pause: { min: 1, max: 60 },
};

/** What the player has chosen; own - his numbers as he types them, null - he has not touched them: they are those of "usual". */
export interface Choice {
	/** null - he has not chosen: the usual number, or the most the memory carries. */
	bots: number | null;
	pace: Pace;
	own: Record<Field, string> | null;
}

export const FIRST_CHOICE: Choice = { bots: null, pace: "usual", own: null };

const CHOICE_KEY = "l2sp.withPopulation";
const OFF = "off";

/** The bots come with the server unless the player said no. */
export function storedPopulationChoice(): boolean {
	return localStorage.getItem(CHOICE_KEY) !== OFF;
}

export function savePopulationChoice(takes: boolean): void {
	if (takes) {
		localStorage.removeItem(CHOICE_KEY);
	} else {
		localStorage.setItem(CHOICE_KEY, OFF);
	}
}

/** The memory of the server carries so many; nobody knows - it does. */
function carries(bots: number, most: number | null): boolean {
	return most === null || bots <= most;
}

function offered(most: number | null, above: number): number[] {
	return BOTS.filter((count) => count > above && count <= (most ?? UNKNOWN_MOST));
}

/** Some of the numbers are closed: the memory of the server does not carry them. */
export function isShort(most: number | null): most is number {
	return BOTS.some((count) => !carries(count, most));
}

/** The number of bots that is chosen now; null - the memory carries none of those offered. `above` - of the view: 0 for a world without bots. */
export function botsOf({ bots }: Choice, most: number | null, above = 0): number | null {
	if (bots !== null && bots > above && carries(bots, most)) {
		return bots;
	}
	const numbers = offered(most, above);
	const near = numbers.filter((count) => count <= (bots ?? USUAL_BOTS));
	return near.at(-1) ?? (above > 0 ? numbers[0] : null) ?? null;
}

/** The numbers that can be chosen: only what the memory carries. One that was ordered past them stands among them. */
export function counts({ bots }: Choice, most: number | null, above = 0): number[] {
	const numbers = offered(most, above);
	return bots === null || bots <= above || numbers.includes(bots) || !carries(bots, most) ? numbers : [...numbers, bots].sort((a, b) => a - b);
}

/** A number of the page; gb - so much memory the server has to have for it, null - it can be chosen. */
export interface Offer {
	bots: number;
	gb: number | null;
}

/** The numbers of the page, the closed ones after those that can be chosen. While nobody knows the memory nothing is said to be too much for it,
 * and a number no size of the memory carries is not shown. */
export function offers(choice: Choice, most: number | null, above: number, sizes: readonly Pick<Variant, "gb" | "bots">[]): Offer[] {
	const open = counts(choice, most, above).map((bots): Offer => ({ bots, gb: null }));
	const closed = BOTS.filter((count) => count > above && !carries(count, most)).flatMap((count): Offer[] => {
		const enough = sizes.filter(({ bots }) => bots >= count).map(({ gb }) => gb);
		return enough.length > 0 ? [{ bots: count, gb: Math.min(...enough) }] : [];
	});
	return [...open, ...closed];
}

function waves(bots: number, [first, wave, pause]: Numbers): Waves {
	return { bots, first, wave, pause };
}

/** The numbers of a pace, by the bots that are still to come; of a number that is not in the table - by the next one in it. */
export function paced(bots: number, pace: Exclude<Pace, "own">, there = 0): Waves {
	const row = TABLE.find((one) => bots - there <= one.bots) ?? TABLE[TABLE.length - 1]!;
	return waves(bots, row[pace]);
}

/** What stands in the three fields. */
export function fieldsOf({ own }: Choice, bots: number, there = 0): Record<Field, string> {
	const { first, wave, pause } = paced(bots, "usual", there);
	return own ?? { first: String(first), wave: String(wave), pause: String(pause) };
}

/** null - it is not a whole number of these bounds. Zero is a number. */
export function numberOf(field: Field, typed: string): number | null {
	const plain = typed.trim();
	const { min, max } = LIMITS[field];
	const number = /^\d{1,4}$/.test(plain) ? Number(plain) : NaN;
	return number >= min && number <= max ? number : null;
}

/** What stands in the world already. */
export type Over = Pick<PopulationView, "there" | "above">;
export const NOBODY: Over = { there: 0, above: 0 };

/** What would be ordered; null - a number of the player is wrong, or the memory carries nobody. */
export function wavesOf(choice: Choice, most: number | null, { there, above }: Over = NOBODY): Waves | null {
	const bots = botsOf(choice, most, above);
	if (bots === null) {
		return null;
	}
	if (choice.pace !== "own") {
		return paced(bots, choice.pace, there);
	}
	const typed = fieldsOf(choice, bots, there);
	const [first, wave, pause] = FIELDS.map((field) => numberOf(field, typed[field]));
	return first == null || wave == null || pause == null ? null : { bots, first, wave, pause };
}

/** The choice an order was made of, for "Change". */
export function choiceOf(order: Waves, there = 0): Choice {
	const { bots, first, wave, pause } = order;
	const same = (["usual", "fast", "smooth"] as const).find((pace) => {
		const one = paced(bots, pace, there);
		return one.first === first && one.wave === wave && one.pause === pause;
	});
	return { bots, pace: same ?? "own", own: same ? null : { first: String(first), wave: String(wave), pause: String(pause) } };
}

/** What "Setup" begins with: what the player has chosen on the page, or what he ordered with the installation that broke off, or the usual. */
export function installChoice(chosen: Choice | null, setup: Pick<Setup, "last"> | null): Choice {
	const ordered = setup?.last?.population;
	return chosen ?? (ordered ? choiceOf(ordered) : FIRST_CHOICE);
}

/** How many waves bring `rest` bots, at random from one to `wave` in each: the same formula is in AiPopulation.java, and
 * tools\population_test\waves_table.txt holds the two together. */
export function wavesFor(rest: number, wave: number): number {
	return Math.ceil((2 * rest) / (wave + 1));
}

/** A bot of the first wave comes in about so many seconds. */
const BOT_SECONDS = 2;

/** About how many minutes the whole order takes from the first bot. */
export function minutesOf({ bots, first, wave, pause }: Waves, there = 0): number {
	const missing = Math.max(bots - there, 1);
	const now = Math.min(first, missing - 1);
	return (wavesFor(missing - now, wave) - 1) * pause + (now * BOT_SECONDS) / 60;
}

export interface Span {
	word: WordKey;
	args: Record<string, number>;
}

const FORMS: Partial<Record<Intl.LDMLPluralRule, "one" | "few">> = { one: "one", few: "few" };

function counted(unit: "minutes" | "hours", count: number, lang: "ru" | "en"): Span {
	const form = FORMS[new Intl.PluralRules(lang).select(count)] ?? "many";
	return { word: `population.${unit}.${form}`, args: { count } };
}

/** The time in words, roughly, as the waves are: to 5 minutes in the first hour, to 15 after it. */
export function spanOf(minutes: number, lang: "ru" | "en"): Span[] {
	const to = (step: number) => Math.round(minutes / step) * step;
	const rough = minutes < 10 ? Math.max(1, Math.round(minutes)) : minutes < 57.5 ? to(5) : to(15);
	const [hours, rest] = [Math.floor(rough / 60), rough % 60];
	return [...(hours > 0 ? [counted("hours", hours, lang)] : []), ...(rest > 0 ? [counted("minutes", rest, lang)] : [])];
}

/** How they come, in one line. */
export function howOf({ bots, first, wave, pause }: Waves, there = 0): { word: WordKey; args: Record<string, number> } {
	if (first >= bots - there - 1) {
		return { word: "population.how.once", args: {} };
	}
	return first === 0 ? { word: "population.how.waves", args: { wave, pause } } : { word: "population.how", args: { first, wave, pause } };
}

/** What step 39 says in English, and the same for the player. tests\population.test.ts looks them up in the step. */
export const REASONS = [
	["the server is not set up", "population.reason.notSetUp"],
	["the bots are of an older build", "population.reason.oldBuild"],
	["the world is being changed", "population.reason.changes"],
	["the numbers are out of range", "population.reason.numbers"],
	["step 39 already runs", "population.reason.runs"],
] as const satisfies readonly (readonly [string, WordKey])[];

/** null - these words are not known: only what the step says is shown. */
export function populationReason({ kind, details }: StepFailure): WordKey | null {
	if (kind === "noStep") {
		return null;
	}
	return kind === "failed" ? (REASONS.find(([said]) => details?.includes(said))?.[1] ?? null) : `population.failed.${kind === "timedOut" || kind === "busy" || kind === "closed" ? kind : "notStarted"}`;
}

/** The installation came to its end without the order: the world is ready all the same. */
export function notPlaced(also: JobEnd["also"][number]): { stage: StageId; lines: Line[]; details: string | null } {
	const reason = populationReason(also.failure);
	return { stage: also.stage, lines: [{ word: "population.notPlaced", tone: "attention" }, ...(reason ? [{ word: reason, tone: "attention" } as const] : [])], details: also.failure.details };
}

/** Whether "Install" offers to settle the world too. */
export function offersPopulation(setup: Setup, view: PopulationView | null): boolean {
	return view !== null && view.locked !== "noStep" && view.state.kind === "empty" && setup.install.stages.length > 0 && setup.install.closed === null && elsewhere(setup) === null;
}

/** What "Install" orders with the server. wrong - the tick is on, and a number of the player is wrong: nothing is begun with it. */
export function withInstall(setup: Setup, view: PopulationView | null, takes: boolean, choice: Choice): { waves: Waves | null; wrong: boolean } {
	const most = view?.most ?? null;
	if (!offersPopulation(setup, view) || !takes || botsOf(choice, most) === null) {
		return { waves: null, wrong: false };
	}
	const order = wavesOf(choice, most);
	return { waves: order, wrong: order === null };
}

/** The arguments of a command: the numbers of an order go to the core one by one. */
export function argsOf(order: Order): Record<string, unknown> {
	const { kind, ...args } = order;
	return kind === "orderPopulation" && "waves" in args ? { ...args.waves } : args;
}

export interface PopulationButton {
	/** choose, more and change open the window of the choice, stop - the question. */
	act: "choose" | "more" | "change" | "cancel" | "stop";
	word: WordKey;
}

export interface PopulationShown {
	/** What is ordered. */
	order: Waves | null;
	lines: Line[];
	/** The words of step 39 or of Windows as they are. */
	details: string | null;
	buttons: PopulationButton[];
	/** wait - an order is being written; lock - `lines` say why; closed - another press is on its way. */
	mark: "wait" | "lock" | "closed" | null;
}

type Seen = Pick<ProjectState, "population" | "setup"> & { verdict: Pick<ProjectState["verdict"], "ready" | "world"> };

const CHOOSE: PopulationButton = { act: "choose", word: "population.go" };
const MORE: PopulationButton = { act: "more", word: "population.more" };
const CHANGE: PopulationButton = { act: "change", word: "population.change" };
const CANCEL: PopulationButton = { act: "cancel", word: "population.cancel" };
const STOP: PopulationButton = { act: "stop", word: "population.stop" };

/** The world has bots of its own or of an order from here, and more can be ordered. Whether the memory carries them the window says. */
export function mayAdd({ state, adds, above }: PopulationView): boolean {
	return adds && above < BOTS.at(-1)! && (state.kind === "settled" || (state.kind === "goes" && state.ours));
}

/** An order that is not carried out yet: when its bots begin to come. */
function waits({ state, there }: PopulationView, awake: boolean): WordKey {
	if (there > 0) {
		return !awake ? "population.waits.world.more" : state.kind === "ordered" ? "population.waits.server.more" : "population.waits.soon";
	}
	return !awake ? "population.waits.world" : state.kind === "ordered" ? "population.waits.server" : "population.waits.player";
}

/** What the server says of an order, as long as it means something: over a settled world only that it was not understood. */
function refusalOf({ state, refused }: PopulationView): PopulationView["refused"] {
	return state.kind !== "settled" || refused === "format" || refused === "numbers" ? refused : null;
}

/** What Home says of the bots of the world; null - nothing: there is no server yet, this version cannot do it, or nothing can be added. */
export function homePopulation(state: Seen, busy: Busy | null, refused: { details: string } | null = null, pressed: StepFailure | null = null): PopulationShown | null {
	const { population, setup, verdict } = state;
	if (!population || !verdict.ready || population.locked === "noStep" || population.locked === "notInstalled" || (setup?.job && !setup.job.background)) {
		return null;
	}
	const { state: now, work, locked } = population;
	const awake = verdict.world === "running";
	const writes = work ?? (busy === "orderPopulation" ? "order" : busy === "cancelPopulation" ? "cancel" : null);
	const failure = writes ? null : (pressed ?? population.failure);
	const lines: Line[] = [];
	let order: Waves | null = null;
	let buttons: PopulationButton[] = [];
	switch (now.kind) {
		case "settled":
			if (!mayAdd(population)) {
				return null;
			}
			lines.push({ word: "population.there", args: { bots: now.bots }, tone: "quiet" });
			buttons = [MORE];
			break;
		case "empty":
			lines.push({ word: "population.empty", tone: "quiet" });
			buttons = [CHOOSE];
			break;
		case "unknown":
			return { order, lines: [{ word: "population.unknown", tone: "quiet" }], details: null, buttons, mark: null };
		case "oldBuild":
			return { order, lines: [{ word: "population.oldBuild", tone: "attention" }], details: null, buttons, mark: null };
		case "ordered":
		case "waiting":
			order = now.order;
			lines.push({ word: waits(population, awake), tone: "quiet" });
			buttons = [CHANGE, now.kind === "ordered" && now.goes ? STOP : CANCEL];
			break;
		case "goes":
			lines.push({ word: "population.goes", args: { created: now.created, all: now.all }, tone: "ok" });
			if (!awake) {
				lines.push({ word: "population.goes.asleep", tone: "quiet" });
			}
			if (now.ours) {
				buttons = mayAdd(population) ? [MORE, STOP] : [STOP];
			} else {
				lines.push({ word: "population.goes.gm", tone: "quiet" });
			}
			break;
		case "stopping":
			lines.push({ word: awake ? "population.stopping" : "population.stopping.asleep", tone: "quiet" });
			break;
	}
	if (writes) {
		lines.push({ word: `population.writes.${writes}`, tone: "attention" });
		return { order, lines, details: null, buttons, mark: "wait" };
	}
	if (failure || refused) {
		const reason = failure && populationReason(failure);
		lines.push({ word: "population.failed", tone: "attention" }, ...(reason ? [{ word: reason, tone: "attention" } as const] : []));
	} else {
		const said = refusalOf(population);
		lines.push(...(said ? [{ word: `population.refused.${said}`, tone: "attention" } as const] : []));
	}
	if (locked === "updating") {
		lines.push({ word: "population.locked.updating", tone: "quiet" });
	}
	return { order, lines, details: refused?.details ?? failure?.details ?? null, buttons, mark: locked ? "lock" : busy ? "closed" : null };
}

/** The window of the choice is of use: the world can still take an order. */
export function mayOrder(view: PopulationView | null): boolean {
	const kind = view?.state.kind;
	return kind === "empty" || kind === "ordered" || kind === "waiting" || (view !== null && mayAdd(view));
}

/** The question before the stop is of use: bots of an order from here still come. */
export function mayStop(view: PopulationView | null): boolean {
	const state = view?.state;
	return state?.kind === "goes" ? state.ours : state?.kind === "ordered" && state.goes;
}

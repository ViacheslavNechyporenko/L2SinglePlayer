// The rates of the world on the tab "Rates" of the settings (ADR-2002): what the file says, what is typed over it, and what goes
// into step 33 of the setup. The rates of a party and of a pet lie in the file as multipliers on top of RateXp and RateSp; the page
// shows and takes the total ones. What may be written is decided by the core (src-tauri\src\server_rates.rs) and by the step once
// more. No DOM and no React here: tests\rates.test.ts runs it.

export const MAIN_KEYS = ["RateXp", "RateSp", "RatePartyXp", "RatePartySp", "PetXpRate", "ADENA"] as const;
/** Chance x amount = the rate of the experience, while they keep up with it. */
export const PARITY_KEYS = [
	"DeathDropChanceMultiplier",
	"DeathDropAmountMultiplier",
	"SpoilDropChanceMultiplier",
	"SpoilDropAmountMultiplier",
] as const;
export const MORE_KEYS = [
	"RateQuestRewardXP",
	"RateQuestRewardSP",
	"RateQuestRewardAdena",
	"RateQuestReward",
	"RaidDropChanceMultiplier",
	"RaidDropAmountMultiplier",
	"DropMaxOccurrencesNormal",
	"RateDropManor",
] as const;

type ParityKey = (typeof PARITY_KEYS)[number];
export type RateKey = (typeof MAIN_KEYS)[number] | ParityKey | (typeof MORE_KEYS)[number];
/** The first two of MAIN_KEYS stand before what counts from them. */
export const RATE_KEYS: readonly RateKey[] = [...MAIN_KEYS, ...PARITY_KEYS, ...MORE_KEYS];

/** The multiplier of the file stands on top of this rate. */
const BASE: Partial<Record<RateKey, "RateXp" | "RateSp">> = { RatePartyXp: "RateXp", RatePartySp: "RateSp", PetXpRate: "RateXp" };
/** The core cuts the pieces of a stack to a whole number (NpcTemplate, Quest.rewardItems), and most things come one by one. */
const PIECES: readonly RateKey[] = ["DeathDropAmountMultiplier", "SpoilDropAmountMultiplier", "RaidDropAmountMultiplier", "RateQuestReward"];
/** What is typed here is rounded to the nearest whole number, a half up. The core reads the last two only as whole. */
const WHOLE: readonly RateKey[] = [...PIECES, "DropMaxOccurrencesNormal", "RateDropManor"];
/** No rate is below it: less than that becomes it (owner, 25.12). A number the file has already is shown as it is. */
const LEAST = 1;
const MOST = 10_000;

/** The values of the file as they are written there; a key it does not have is not here. */
export type RateValues = Partial<Record<RateKey, string>>;

/** What the player changed and did not save yet. */
export interface RatesDraft {
	/** As it is typed; of a party and of a pet - the total rate. */
	typed: RateValues;
	/** The multipliers of a party and of a pet a preset has put; without one that of the file stays, and the total follows its base. */
	ratio: RateValues;
	/** Whether the drop and the spoil keep up with the experience; null - as in the file. */
	parity: boolean | null;
}

export const NO_DRAFT: RatesDraft = { typed: {}, ratio: {}, parity: null };

export type Problem = "number" | "digits" | "tooBig";

export interface RateField {
	text: string;
	/** Why it cannot be typed in: the file has no such key; it is counted from the experience; the rate it counts from is not a number. */
	closed: "absent" | "parity" | "base" | null;
	problem: Problem | null;
	/** What is written for the number typed here, when that is another one: rounded, or not below 1. */
	rounded: string | null;
	/** The file has a fraction where a single thing gets nothing of it. */
	broken: boolean;
	/** What the file says, when that is another number. */
	was: string | null;
}

export interface RatesView {
	fields: Record<RateKey, RateField>;
	/** null - there is nothing to count: the file has not all of the keys. */
	parity: boolean | null;
	/** What goes into the step. */
	changes: Record<string, string>;
	/** The fields to put right first. */
	wrong: RateKey[];
}

/** Without the zeros at the end, and never with an exponent. */
function trimmed(value: number, digits: number): string {
	return value.toFixed(digits).replace(/\.?0+$/, "");
}

/** As the step writes it. */
const written = (value: number) => trimmed(value, 8);
/** A total rate with as many digits as may be typed: 25 x 0.66666667 is 16.6667, and what was saved is seen again as it was typed. */
const total = (value: number) => trimmed(value, 4);

function fileNumber(text: string | undefined): number | null {
	return text !== undefined && /^(\d+\.?\d*|\.\d+)$/.test(text) ? Number(text) : null;
}

const plain = (text: string) => text.trim().replace(",", ".");
/** The number that is written for what is typed; the text is one problemOf takes. */
function meant(key: RateKey, text: string): number {
	const value = Number(plain(text));
	return Math.max(LEAST, WHOLE.includes(key) ? Math.round(value) : value);
}

export function problemOf(key: RateKey, text: string): Problem | null {
	const typed = plain(text);
	if (!/^\d+(\.\d+)?$/.test(typed)) {
		return "number";
	}
	if (Number(typed) > MOST) {
		return "tooBig";
	}
	return !WHOLE.includes(key) && /\.\d{5}/.test(typed) ? "digits" : null;
}

/** The rule of the project (ADR-0083, Get-L2ParityRates of steps 10 and 16): the spoil has all of the rate in the amount, the drop
 * its rounded root, and the chance takes the rest. */
export function parityOf(experience: number): Record<ParityKey, string> {
	const drop = Math.max(1, Math.round(Math.sqrt(experience)));
	const spoil = Math.max(1, Math.floor(experience));
	const rest = (amount: number) => written(Math.round((experience / amount) * 10_000) / 10_000);
	return {
		DeathDropChanceMultiplier: rest(drop),
		DeathDropAmountMultiplier: written(drop),
		SpoilDropChanceMultiplier: rest(spoil),
		SpoilDropAmountMultiplier: written(spoil),
	};
}

const isParityKey = (key: RateKey): key is ParityKey => (PARITY_KEYS as readonly RateKey[]).includes(key);

/** Whether the file keeps the rule; null - it has not all of the keys. */
function fileParity(values: RateValues): boolean | null {
	if (["RateXp" as const, ...PARITY_KEYS].some((key) => values[key] === undefined)) {
		return null;
	}
	const experience = fileNumber(values.RateXp);
	if (experience === null || experience === 0) {
		return false;
	}
	const rule = parityOf(experience);
	return PARITY_KEYS.every((key) => {
		const value = fileNumber(values[key]);
		return value !== null && written(value) === rule[key];
	});
}

/** What the page shows of the file alone; null - nothing to show. */
function fileText(values: RateValues, key: RateKey): string | null {
	const text = values[key];
	const value = fileNumber(text);
	if (text === undefined || value === null) {
		return text ?? null;
	}
	const base = BASE[key];
	if (!base) {
		return written(value);
	}
	const from = fileNumber(values[base]);
	return from === null ? null : total(value * from);
}

/** A field, and what the step would write for it; null - it stays as it is in the file. */
type Counted = Omit<RateField, "was" | "rounded" | "broken"> & { write: string | null };

function countField(values: RateValues, draft: RatesDraft, key: RateKey, parity: boolean, baseNumber: number | null): Counted {
	const inFile = values[key];
	if (inFile === undefined) {
		return { text: "", closed: "absent", problem: null, write: null };
	}
	if (parity && isParityKey(key)) {
		const text = baseNumber ? parityOf(baseNumber)[key] : "";
		return { text, closed: "parity", problem: null, write: text || null };
	}
	const typed = draft.typed[key];
	const problem = typed === undefined ? null : problemOf(key, typed);
	const base = BASE[key];
	if (!base) {
		return { text: typed ?? fileText(values, key) ?? "", closed: null, problem, write: typed === undefined || problem ? null : written(meant(key, typed)) };
	}
	if (!baseNumber) {
		return { text: typed ?? "", closed: "base", problem: null, write: null };
	}
	const kept = fileNumber(draft.ratio[key] ?? inFile);
	const untouched = kept === null ? inFile : total(kept * baseNumber);
	// The base went down so far that the share of it is no rate any more.
	if (typed === undefined && draft.typed[base] !== undefined && kept !== null && kept * baseNumber < LEAST) {
		return { text: written(LEAST), closed: null, problem: null, write: written(LEAST / baseNumber) };
	}
	// The same total typed again: the multiplier may have more digits than the page shows.
	if (typed === undefined || (problem === null && fileNumber(untouched) === meant(key, typed))) {
		return { text: typed ?? untouched, closed: null, problem: null, write: draft.ratio[key] ?? null };
	}
	if (problem) {
		return { text: typed, closed: null, problem, write: null };
	}
	const ratio = meant(key, typed) / baseNumber;
	return ratio > MOST ? { text: typed, closed: null, problem: "tooBig", write: null } : { text: typed, closed: null, problem: null, write: written(ratio) };
}

export function viewRates(values: RateValues, draft: RatesDraft): RatesView {
	const inFile = fileParity(values);
	const parity = inFile === null ? null : (draft.parity ?? inFile);
	const fields = {} as Record<RateKey, RateField>;
	const changes: Record<string, string> = {};
	const wrong: RateKey[] = [];
	for (const key of RATE_KEYS) {
		const base = isParityKey(key) ? "RateXp" : BASE[key];
		const from = base && fields[base];
		const baseNumber = from && from.problem === null ? fileNumber(plain(from.rounded ?? from.text)) : null;
		const { write, ...field } = countField(values, draft, key, parity === true, baseNumber);
		const before = fileText(values, key);
		const seen = fileNumber(plain(field.text));
		const own = draft.typed[key] !== undefined && field.closed === null && field.problem === null;
		const now = own ? meant(key, field.text) : seen;
		fields[key] = {
			...field,
			rounded: now === null || now === seen ? null : written(now),
			broken: now !== null && field.problem === null && PIECES.includes(key) && !Number.isInteger(now),
			was: now === null || (before !== null && now === fileNumber(before)) ? null : before,
		};
		if (field.problem) {
			wrong.push(key);
		}
		const number = fileNumber(values[key]);
		if (write !== null && (number === null || written(number) !== write)) {
			changes[key] = write;
		}
	}
	return { fields, parity, changes, wrong };
}

function without(values: RateValues, keys: readonly RateKey[]): RateValues {
	return Object.fromEntries(Object.entries(values).filter(([key]) => !keys.includes(key as RateKey)));
}

/** A field as it is without what was typed in it. */
export function untyped(draft: RatesDraft, key: RateKey): RatesDraft {
	return { ...draft, typed: without(draft.typed, [key]) };
}

/** The text of a field; the one that stands there anyway is no change. */
export function typeRate(values: RateValues, draft: RatesDraft, key: RateKey, text: string): RatesDraft {
	const back = untyped(draft, key);
	return viewRates(values, back).fields[key].text === text ? back : { ...back, typed: { ...back.typed, [key]: text } };
}

/** What is typed becomes the number that is written; for the moment the field is left. */
export function roundRate(values: RateValues, draft: RatesDraft, key: RateKey): RatesDraft {
	const { rounded } = viewRates(values, draft).fields[key];
	return rounded === null ? draft : typeRate(values, draft, key, rounded);
}

/** Of what the file says already nothing is left: after a save, and after somebody else has changed the file. */
export function settled(values: RateValues, draft: RatesDraft): RatesDraft {
	const inFile = fileParity(values);
	const ratio = Object.entries(draft.ratio).filter(([key, value]) => {
		const number = fileNumber(values[key as RateKey]);
		return number === null || written(number) !== value;
	});
	const parity = inFile === null || inFile === draft.parity ? null : draft.parity;
	let next: RatesDraft = { ...draft, ratio: Object.fromEntries(ratio), parity };
	for (const key of RATE_KEYS) {
		const typed = next.typed[key];
		if (typed === undefined) {
			continue;
		}
		const back = untyped(next, key);
		const text = viewRates(values, back).fields[key].text;
		if (problemOf(key, typed) === null && meant(key, typed) === fileNumber(text)) {
			next = back;
		}
	}
	return next;
}

/** Off, the four numbers stay as they are seen, and may be typed in. */
export function switchParity(values: RateValues, draft: RatesDraft, on: boolean): RatesDraft {
	const typed = without(draft.typed, PARITY_KEYS);
	if (!on) {
		const { fields } = viewRates(values, draft);
		for (const key of PARITY_KEYS) {
			if (fields[key].text !== "") {
				typed[key] = fields[key].text;
			}
		}
	}
	return settled(values, { ...draft, typed, parity: on });
}

/** The numbers of the two presets (owner's quiz 05.12). A party and a pet have the main rate in both, the drop and the spoil keep up
 * with the experience. "project" is what step 10 of the setup writes on a new server, "retail" - the defaults of Mobius. */
const PRESETS = {
	retail: {
		RateXp: "1",
		RateSp: "1",
		ADENA: "1",
		RateQuestRewardXP: "1",
		RateQuestRewardSP: "1",
		RateQuestRewardAdena: "1",
		RateQuestReward: "1",
		RaidDropChanceMultiplier: "1",
		RaidDropAmountMultiplier: "1",
		DropMaxOccurrencesNormal: "2",
		RateDropManor: "1",
	},
	project: {
		RateXp: "25",
		RateSp: "25",
		ADENA: "25",
		RateQuestRewardXP: "2",
		RateQuestRewardSP: "2",
		RateQuestRewardAdena: "2",
		RateQuestReward: "1",
		RaidDropChanceMultiplier: "2",
		RaidDropAmountMultiplier: "1",
		DropMaxOccurrencesNormal: "2",
		RateDropManor: "3",
	},
} satisfies Record<string, RateValues>;

export type Preset = keyof typeof PRESETS;
export const PRESET_NAMES = Object.keys(PRESETS) as Preset[];

/** Fills the fields; it is saved as anything typed is. */
export function presetDraft(values: RateValues, name: Preset): RatesDraft {
	const numbers: RateValues = PRESETS[name];
	// A file without all of the keys of the rule: the numbers alone.
	const typed = fileParity(values) === null ? { ...numbers, ...parityOf(Number(numbers.RateXp)) } : numbers;
	const present = Object.entries(typed).filter(([key]) => values[key as RateKey] !== undefined);
	const ratio = Object.keys(BASE).filter((key) => values[key as RateKey] !== undefined);
	return settled(values, { typed: Object.fromEntries(present), ratio: Object.fromEntries(ratio.map((key) => [key, "1"])), parity: true });
}

/** The preset the fields show now, all of it. */
export function presetOf(values: RateValues, draft: RatesDraft): Preset | null {
	const shown = viewRates(values, draft).fields;
	const number = ({ text, rounded }: RateField) => fileNumber(plain(rounded ?? text));
	return (
		PRESET_NAMES.find((name) => {
			const wanted = viewRates(values, presetDraft(values, name)).fields;
			return RATE_KEYS.every((key) => number(shown[key]) === number(wanted[key]));
		}) ?? null
	);
}

export function isBlank({ typed, ratio, parity }: RatesDraft): boolean {
	return parity === null && Object.keys(typed).length === 0 && Object.keys(ratio).length === 0;
}

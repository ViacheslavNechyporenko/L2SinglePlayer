// The live world on the screens "Settings" and "Intelligence" (ADR-2001): the parts of the state of the server, the actions of its
// pages, and the one look that brings the settings and the parts together. The core gives the parts as the server says them
// (src-tauri\src\module_api.rs) and makes the paths and the bodies of the actions itself (src-tauri\src\world_action.rs).
// A server older or newer than the launcher may lack a part or a field: what a screen can do without is optional here, so a screen
// asks for it through the readers below or with "?.". The readers need no DOM: tests\worldState.test.ts.
import { useCallback, useEffect, useRef, useState } from "react";
import {
	afterPoll,
	draftAfter,
	draftsAfter,
	SettingsPoll,
	TYPED,
	writtenOther,
	type AuthorScreen,
	type AuthorSettings,
	type Outcome,
	type RowNote,
	type SettingsCore,
	type View,
} from "./authorSettings";
import { Answers } from "./schedule";

// ------------------------------------------------------------------------------------------------------------------ the parts

/** The parts of the state, by their names on the server. null or absent - the server did not give it. */
export interface WorldParts {
	cloud?: CloudPart | null;
	tutor?: TutorPart | null;
	agent?: AgentPart | null;
	modes?: ModesPart | null;
	companions?: Companion[] | null;
	puppets?: Puppet[] | null;
	banter?: BanterPart | null;
	voice?: VoicePart | null;
	local?: LocalPart | null;
	traders?: TradersPart | null;
	signs?: SignsPart | null;
	crystals?: CrystalsPart | null;
	world?: WorldPart | null;
}

/** Whether the server can be put to sleep from outside and what goes on with it. The screens take it from ProjectState.sleep: the core
 * checks whose world it is and follows it. */
export interface WorldPart {
	stop?: boolean;
	why?: string | null;
	home?: string;
	phase?: "up" | "countdown" | "saving" | "cancelling" | "broken" | null;
	kind?: "stop" | "restart" | null;
	by?: "console" | "other" | null;
	left?: number;
	players?: number;
}

/** Dollars for a million tokens; known: false - the server knows no price of this model. */
export interface CloudPrice {
	in?: number;
	out?: number;
	known?: boolean;
}

export interface CloudUsage {
	requests?: number;
	in?: number;
	out?: number;
	usd?: number;
}

/** One of the last requests to the cloud. */
export interface CloudRequest {
	time?: string;
	/** "-" - the page itself (the test of the connection). */
	bot?: string;
	what?: string;
	model?: string;
	in?: number;
	out?: number;
	ms?: number;
	result?: string;
}

/** The cloud model (AiCloud.statusJson). */
export interface CloudPart {
	/** Requests can go now; otherwise `reason` says why not, in Russian. */
	ready?: boolean;
	reason?: string | null;
	enabled?: boolean;
	kind?: string;
	url?: string;
	model?: string;
	strongModel?: string;
	effort?: string;
	timeoutSeconds?: number;
	strongMinutes?: number;
	/** There is a key. The key itself never comes to the page. */
	keySet?: boolean;
	/** Why the saved key is of no use, in the words of the server (saved for another address); null - no such reason. */
	keyReason?: string | null;
	price?: CloudPrice | null;
	strongPrice?: CloudPrice | null;
	priceNote?: string | null;
	/** 0 - without a limit. */
	limits?: { tokensPerHour?: number; tokensPerDay?: number; usdPerDay?: number } | null;
	hour?: CloudUsage | null;
	day?: CloudUsage | null;
	/** The file of the usage is broken: the cloud waits until the counters are reset. */
	usageBroken?: boolean;
	pauseUntil?: string | null;
	/** The newest first. */
	recent?: CloudRequest[] | null;
	/** The settings as in the file: what the action "cloudSettings" changes (CloudKind, CloudModel...). */
	ini?: Record<string, string> | null;
}

/** The mentor of the bots (AiTutor.state). */
export interface TutorPart {
	on?: boolean;
	reason?: string | null;
	/** Every bot may get its help, not only the picked ones. */
	all?: boolean;
	usdHour?: number;
	usdDay?: number;
	/** 0 - without a limit. */
	limitHour?: number;
	limitDay?: number;
	/** Whom it leads now. */
	drives?: string[] | null;
	journal?: string[] | null;
}

export type GuideState = "DRAFT" | "TRIAL" | "READY" | "APPROVED" | "REJECTED";

export interface AgentGuide {
	kind: "quest" | "raid";
	/** Of the quest or of the boss. */
	id: number;
	name?: string;
	/** Another word - a state of a newer server. */
	state?: GuideState | (string & {});
	/** The state in Russian words of the server. */
	words?: string;
	/** What was found out. */
	text?: string;
	/** What is corrected, one line each. */
	steps?: string[] | null;
	/** How many did it and how many did not (countOf): a number; the author's page takes names as well. */
	passed?: string[] | number | null;
	failed?: string[] | number | null;
	tries?: number;
	/** "" - there was none. */
	lastFail?: string | null;
}

/** A quest that waits for the agent. */
export interface AgentQuest {
	id: number;
	name?: string;
	/** How many times the bots took it, did it, dropped it. */
	taken?: number;
	done?: number;
	dropped?: number;
	/** The agent works on it now. */
	now?: boolean;
}

/** The cloud agent (AiAgent.state). */
export interface AgentPart {
	on?: boolean;
	reason?: string | null;
	/** The most questions to the cloud for one work. */
	steps?: number;
	/** What it does now, one line for each work. */
	now?: string[] | null;
	guides?: AgentGuide[] | null;
	queue?: AgentQuest[] | null;
	journal?: string[] | null;
}

export interface ModesPart {
	/** The mode of the powers: off after every start of the server. */
	powers?: boolean;
}

export interface Companion {
	name: string;
	owner?: string | null;
	serving?: boolean;
	/** It stands and waits by the word of its owner. */
	wait?: boolean;
	online?: boolean;
	/** Claude. */
	main?: boolean;
	/** "" - none. */
	temper?: string | null;
}

/** An animated NPC, monster or boss. */
export interface Puppet {
	name: string;
	id?: number;
	owner: string;
	/** follow, stay, attack. */
	order?: string;
	/** mob, guard, merchant, raid, epic. */
	kind?: string;
	/** "" - none. */
	temper?: string | null;
}

export interface BanterOwner {
	owner: string;
	running?: boolean;
	/** Seconds since the last talk; -1 - there was none. */
	last?: number;
	topic?: string | null;
	speakers?: string[] | null;
	/** Seconds until the next one; -1 - not planned. */
	next?: number;
}

/** The talk of the companions among themselves. */
export interface BanterPart {
	enabled?: boolean;
	/** Minutes of silence. */
	min?: number;
	max?: number;
	owners?: BanterOwner[] | null;
}

export interface VoicePart {
	/** Seconds; -1 - never since the start of the server (helperAlive). */
	helperSeenAgoSec?: number;
	queue?: number;
	lastHeard?: string | null;
	lastHeardAgoSec?: number;
	lastTo?: string | null;
	lastSaid?: string | null;
}

/** The addresses of the models on this computer. */
export interface LocalPart {
	chatUrl?: string;
	lifeUrl?: string;
}

/** Prices in adena; below 1 (the server says -1) - there is none (priceText). */
export interface Good {
	id: number;
	name?: string;
	on?: boolean;
	/** The price of the owner; null - the price is counted by the server. */
	price?: number | null;
	auto?: number;
	/** The price of reference: the server refuses a price below it. */
	ref?: number;
	/** What the shop asks now. */
	live?: number;
}

/** The goods of the Luxury Shop. */
export interface TradersPart {
	/** They are on sale: only while the GM shop is off. */
	open?: boolean;
	adenaRate?: number;
	error?: string | null;
	goods?: Good[] | null;
}

/** The Seven Signs. */
export interface SignsPart {
	/** 0 - the recruiting, 1 - the competition (the registration is open), 2 - the results, 3 - the validation. */
	period?: number;
	/** In English, of the core. */
	name?: string;
	cycle?: number;
	/** Until the change of the period. */
	minutes?: number;
	/** The registration is open. */
	open?: boolean;
	/** Changes of the period until the registration opens. */
	steps?: number;
	line?: string;
	/** SignsAlwaysOpen is on: the server refuses "signsNext". */
	keeper?: boolean;
}

/** The list of the crystallization. */
export interface CrystalsPart {
	file?: string;
	enabled?: boolean;
	listed?: number;
	error?: string | null;
	/** When the file was read. */
	read?: string | null;
	/** Orders of the players at work. */
	orders?: number;
}

// ---------------------------------------------------------------------------------------------------------------- the actions

/**
 * All that the page may ask of the server of the world besides a setting. What does not fit is not sent: a name - one line up to 100
 * characters and never empty; `values` - 1 to 40 keys "Cloud...", each value one line up to 200 characters; `price` - 1 to 10 digits.
 */
export type WorldAction =
	/** The list of the bots (botsOf). It comes only by this action: ask for it when a screen shows it. */
	| { kind: "bots" }
	/** The cloud model for a bot, or back to the local one. */
	| { kind: "botCloud"; name: string; cloud: boolean }
	/** The mentor leads the bot, or lets it go. */
	| { kind: "botLead"; name: string; lead: boolean }
	/** Every bot back to the local model. */
	| { kind: "botsLocal" }
	/** The key of the cloud is never one of them: "cloudKey". */
	| { kind: "cloudSettings"; values: Record<string, string> }
	/** The key goes once to the server and is kept nowhere: clear the field after it. */
	| { kind: "cloudKey"; key: string }
	| { kind: "cloudKeyClear" }
	/** Up to 150 seconds; costs a little. The words of the server - lineOf, also of a refusal. */
	| { kind: "cloudTest"; strong: boolean }
	/** Up to 150 seconds. modelsOf. */
	| { kind: "cloudModels" }
	/** The counters of the usage go to zero. */
	| { kind: "usageReset" }
	/** The mode of the powers of the companions. */
	| { kind: "powers"; on: boolean }
	| { kind: "companionRelease"; name: string }
	| { kind: "puppetRelease"; owner: string; name: string }
	/** "again" - look into it once more; "quest" - take this quest first (there may be no guide of it). `guide`: "quest" if absent. */
	| { kind: "agent"; act: "approve" | "reject" | "again" | "quest"; guide?: "quest" | "raid"; id: number }
	/** "auto" - back to the price of the server; "add" - a new item, with a price or without. */
	| { kind: "trader"; op: "on" | "off" | "auto" | "remove"; id: number }
	| { kind: "trader"; op: "price"; id: number; price: string }
	| { kind: "trader"; op: "add"; id: number; price?: string }
	/** The registration opens now: the week is over, the sides and the seals are reset (signsCan). */
	| { kind: "signsOpen" }
	| { kind: "signsNext" }
	/** Reads crystals.json again. Its error comes as a warning. */
	| { kind: "crystalsReload" };
export type ActionKind = WorldAction["kind"];

/** The answer of the server to an action. */
export interface WorldAnswer {
	/** As of a setting: "refused" has the words of the server, "unknown" - nobody knows whether it was done. */
	outcome: Outcome;
	/** Done, and the server says something against it. */
	warning: string | null;
	/** What else the server says: botsOf, lineOf, modelsOf. */
	data: Record<string, unknown> | null;
}

export type ActionResult =
	| ({ kind: "answered" } & WorldAnswer)
	/** Nothing was sent. The words of a known reason: "author.reason.<reason>" ("notAnAction", "busy"). */
	| { kind: "rejected"; reason: string };

/** These change nothing on the server: no new look after them. */
const READS: ActionKind[] = ["bots", "cloudModels"];

/** While the server encrypts the key it does not answer a look: none is sent, or the world would seem gone. */
const HOLDS: (ActionKind | null)[] = ["cloudKey", "cloudKeyClear"];

interface ActorOptions {
	send: (action: WorldAction) => Promise<WorldAnswer>;
	/** The kind under way, then null. */
	onBusy: (kind: ActionKind | null) => void;
	/** The state of the server may be another one now. */
	changed: () => void;
}

/** One action at a time; the second one is told so at once. Never throws. */
export class Actor {
	private readonly options: ActorOptions;
	private running = false;

	constructor(options: ActorOptions) {
		this.options = options;
	}

	async act(action: WorldAction): Promise<ActionResult> {
		if (this.running) {
			return { kind: "rejected", reason: "busy" };
		}
		this.running = true;
		this.options.onBusy(action.kind);
		let result: ActionResult;
		try {
			result = { kind: "answered", ...(await this.options.send(action)) };
		} catch (error) {
			result = { kind: "rejected", reason: String(error) };
		}
		this.running = false;
		this.options.onBusy(null);
		if (result.kind === "answered" && !READS.includes(action.kind)) {
			this.options.changed();
		}
		return result;
	}
}

// ---------------------------------------------------------------------------------------------------------------- the readers

/** The word true in any case, as life.ini and the settings of the cloud are read. */
export function isOn(value: string | null | undefined): boolean {
	return value?.trim().toLowerCase() === "true";
}

/** Who may spend the cloud: nobody; the picked bots; the mentor helps every bot as well. */
export type CloudMode = "off" | "chosen" | "all";

/** null - the server gave no such part. */
export function cloudMode(cloud: CloudPart | null | undefined): CloudMode | null {
	if (!cloud) {
		return null;
	}
	if (cloud.enabled !== true) {
		return "off";
	}
	return isOn(cloud.ini?.CloudTutorAll) ? "all" : "chosen";
}

/** The `values` of "cloudSettings" that make this mode. */
export function modeValues(mode: CloudMode): Record<string, string> {
	return { CloudEnabled: String(mode !== "off"), CloudTutorAll: String(mode === "all") };
}

export interface Share {
	/** 0 to 1, of the bar. */
	part: number;
	/** From 80 percent; from 100. */
	level: "ok" | "warn" | "full";
}

/** The part of a limit that is spent; null - there is no limit (0). */
export function shareOf(used: number | undefined, limit: number | undefined): Share | null {
	if (!limit || !(limit > 0)) {
		return null;
	}
	const part = Math.min(1, Math.max(0, (used ?? 0) / limit));
	return { part, level: part >= 1 ? "full" : part >= 0.8 ? "warn" : "ok" };
}

/** The helper asks the server all the time: silent for longer - it does not work. */
const HELPER_ALIVE_SEC = 10;

/** The voice helper: at work; silent since a moment; not seen since the start of the server. */
export function helperState(voice: VoicePart | null | undefined): "alive" | "silent" | "never" {
	const seen = voice?.helperSeenAgoSec ?? -1;
	return seen < 0 ? "never" : seen <= HELPER_ALIVE_SEC ? "alive" : "silent";
}

export interface Span {
	days: number;
	hours: number;
	minutes: number;
}

/** Whole minutes as days, hours and minutes; null - not known. */
export function spanOf(minutes: number | null | undefined): Span | null {
	if (typeof minutes !== "number" || !Number.isFinite(minutes) || minutes < 0) {
		return null;
	}
	const whole = Math.floor(minutes);
	return { days: Math.floor(whole / 1440), hours: Math.floor((whole % 1440) / 60), minutes: whole % 60 };
}

/** What the buttons of the Seven Signs may do; `keeper` - why there is no "next period". */
export function signsCan(signs: SignsPart | null | undefined): { open: boolean; next: boolean; keeper: boolean } {
	const keeper = signs?.keeper === true;
	return { open: !!signs && signs.open !== true, next: !!signs && !keeper, keeper };
}

/** The period after this one, from 0; null - not known. After the last one (3) the sides, the seals and the score are reset. */
export function nextPeriod(signs: SignsPart | null | undefined): number | null {
	const period = signs?.period;
	return typeof period === "number" && Number.isInteger(period) && period >= 0 && period <= 3 ? (period + 1) % 4 : null;
}

/** "12 500" with no-break spaces; null - there is no price (the server says -1), and that is not "free". */
export function priceText(price: number | null | undefined): string | null {
	if (typeof price !== "number" || !Number.isFinite(price) || price < 1) {
		return null;
	}
	return String(Math.round(price)).replace(/\B(?=(\d{3})+(?!\d))/g, "\u00a0");
}

/** What is wrong with a typed price; null - it may go to the server, which decides. */
export function priceProblem(text: string, ref: number | undefined): "empty" | "notWhole" | "zero" | "belowRef" | null {
	const plain = text.trim();
	if (plain === "") {
		return "empty";
	}
	if (!/^\d{1,10}$/.test(plain)) {
		return "notWhole";
	}
	const price = Number(plain);
	if (price < 1) {
		return "zero";
	}
	return ref !== undefined && ref >= 1 && price < ref ? "belowRef" : null;
}

/** What the owner may say to a guide in its state. */
export function guideActs(guide: AgentGuide): ("approve" | "reject" | "again")[] {
	const not: Record<string, "approve" | "reject" | "again"> = { APPROVED: "approve", REJECTED: "reject", DRAFT: "again" };
	return (["approve", "reject", "again"] as const).filter((act) => act !== not[guide.state ?? ""]);
}

/** How many: a number, or the names of those who did it. */
export function countOf(value: string[] | number | null | undefined): number {
	return Array.isArray(value) ? value.length : (value ?? 0);
}

/** One bot of the action "bots". */
export interface BotLine {
	name: string;
	level?: number;
	class?: string;
	/** Has the cloud model. */
	cloud?: boolean;
	/** The mentor leads it. */
	led?: boolean;
	hourTokens?: number;
	hourUsd?: number;
	dayTokens?: number;
	dayUsd?: number;
	dayRequests?: number;
}

export interface BotList {
	bots: BotLine[];
	/** How many have the cloud model. */
	clouds: number;
	/** Spent today by the bots that are not in the world. */
	restTokens: number;
	restUsd: number;
}

type Data = WorldAnswer["data"];

function numberOf(value: unknown): number {
	return typeof value === "number" && Number.isFinite(value) ? value : 0;
}

/** The answer of "bots"; null - there is no list in it. */
export function botsOf(data: Data): BotList | null {
	if (!Array.isArray(data?.bots)) {
		return null;
	}
	const bots = (data.bots as (BotLine | null)[]).filter((bot): bot is BotLine => typeof bot?.name === "string");
	const clouds = typeof data.clouds === "number" ? data.clouds : bots.filter((bot) => bot.cloud === true).length;
	return { bots, clouds, restTokens: numberOf(data.restTokens), restUsd: numberOf(data.restUsd) };
}

/** The words of the server in the answer of "cloudTest"; null - none. */
export function lineOf(data: Data): string | null {
	return typeof data?.line === "string" && data.line.trim() !== "" ? data.line : null;
}

/** The answer of "cloudModels". */
export function modelsOf(data: Data): string[] {
	return Array.isArray(data?.models) ? data.models.filter((model): model is string => typeof model === "string") : [];
}

// ------------------------------------------------------------------------------------------------------------------- the hook

export interface Watch {
	/** A screen that shows the live world is on view. */
	shown: boolean;
	/** The time of the last check of the launcher: the rhythm of a world that does not live. */
	checkedAt: number | null;
	/** The pages of the game server are open (the check of the launcher). */
	pagesOpen: boolean;
}

export interface WorldScreen {
	/** The rows of life.ini with their drafts, notes and `write`; its own `busy` is the key being written. */
	settings: AuthorScreen;
	/** The parts of the last good answer; null - the world does not live, or another server answers. */
	parts: WorldParts | null;
	/** An action may go: the world lives, and what is shown is fresh. */
	ready: boolean;
	/** The kind of the action under way. A setting may be written meanwhile. */
	busy: ActionKind | null;
	/** Never throws. While another action runs it answers at once: rejected, "busy". */
	act: (action: WorldAction) => Promise<ActionResult>;
}

function without<T>(record: Record<string, T>, key: string): Record<string, T> {
	const rest = { ...record };
	delete rest[key];
	return rest;
}

/**
 * One look for all screens of the live world: it is used once, in App.tsx. Nothing is asked while no such screen is seen; every
 * POLL_MS while the world lives (SettingsPoll).
 */
export function useWorldState(core: SettingsCore, { shown, checkedAt, pagesOpen }: Watch): WorldScreen {
	const [view, setView] = useState<View | null>(null);
	const [failure, setFailure] = useState<string | null>(null);
	const [drafts, setDrafts] = useState<Record<string, string>>({});
	const [writes, setWrites] = useState<string | null>(null);
	const [notes, setNotes] = useState<Record<string, RowNote>>({});
	const [busy, setBusy] = useState<ActionKind | null>(null);
	const last = useRef<View | null>(null);
	const watch = useRef({ shown, pagesOpen });
	watch.current = { shown, pagesOpen };
	const answers = useRef(new Answers<AuthorSettings | null>());
	const poll = useRef<SettingsPoll | null>(null);
	const actor = useRef<Actor | null>(null);
	const writing = useRef(false);
	const acting = useRef<ActionKind | null>(null);

	const show = useCallback((settings: AuthorSettings) => {
		const next = afterPoll(last.current, settings, Date.now());
		last.current = next;
		setView(next);
		setFailure(null);
	}, []);

	useEffect(() => {
		const load = async () => {
			const settings = await answers.current.ofCheck(() =>
				core.settings().catch((error: unknown) => {
					setFailure(String(error));
					return null;
				}),
			);
			if (settings) {
				show(settings);
			}
		};
		const visible = () => document.visibilityState === "visible";
		const current = new SettingsPoll({
			load,
			wanted: () => watch.current.shown && visible() && !HOLDS.includes(acting.current),
			live: () => watch.current.pagesOpen && last.current?.settings.state === "live",
		});
		poll.current = current;
		const onFocus = () => current.now();
		const onVisibility = () => visible() && current.now();
		window.addEventListener("focus", onFocus);
		document.addEventListener("visibilitychange", onVisibility);
		return () => {
			current.stop();
			window.removeEventListener("focus", onFocus);
			document.removeEventListener("visibilitychange", onVisibility);
		};
	}, [core, show]);

	useEffect(() => {
		if (shown) {
			poll.current?.now();
		}
	}, [shown]);

	useEffect(() => {
		poll.current?.checked();
	}, [checkedAt, pagesOpen]);

	const setDraft = useCallback((key: string, text: string | null) => {
		setDrafts((all) => (text === null ? without(all, key) : { ...all, [key]: text }));
	}, []);

	const write = useCallback(
		async (key: string, value: string) => {
			if (writing.current) {
				return;
			}
			writing.current = true;
			setWrites(key);
			setNotes((all) => without(all, key));
			try {
				const answer = await answers.current.ofCommand(() => core.setSetting(key, value));
				show(answer.settings);
				const row = answer.settings.rows.find((one) => one.key.toLowerCase() === key.toLowerCase());
				const fresh = row?.value ?? null;
				const written = answer.outcome.kind === "saved" ? writtenOther(value, fresh) : null;
				setNotes((all) => ({ ...all, [key]: { kind: "outcome", outcome: answer.outcome, written } }));
				if (row && TYPED.includes(row.kind)) {
					setDrafts((all) => draftsAfter(all, key, value, draftAfter(answer.outcome, value, fresh)));
				}
			} catch (error) {
				setNotes((all) => ({ ...all, [key]: { kind: "rejected", details: String(error) } }));
			}
			writing.current = false;
			setWrites(null);
			poll.current?.written();
		},
		[core, show],
	);

	useEffect(() => {
		actor.current = new Actor({
			// A look that began before a change was over may show the world before it.
			send: (action) => {
				const ask = () => core.worldAction(action);
				return READS.includes(action.kind) ? ask() : answers.current.ofCommand(ask);
			},
			onBusy: (kind) => {
				const held = HOLDS.includes(acting.current);
				acting.current = kind;
				setBusy(kind);
				if (held) {
					// The clock may have come meanwhile and asked nothing.
					poll.current?.written();
				}
			},
			changed: () => poll.current?.now(),
		});
	}, [core]);

	const act = useCallback(async (action: WorldAction): Promise<ActionResult> => {
		return actor.current?.act(action) ?? { kind: "rejected", reason: "busy" };
	}, []);

	return {
		settings: { view, failure, drafts, setDraft, busy: writes, notes, write: (key, value) => void write(key, value) },
		parts: view?.settings.parts ?? null,
		ready: view !== null && view.settings.state === "live" && !view.stale,
		busy,
		act,
	};
}

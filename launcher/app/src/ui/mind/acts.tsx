// The actions of the screen "Intelligence": one at a time, each with a place where its answer is told; and the list of the bots,
// which comes only by an action of its own. An action never goes into the state of the page: one of them carries the key.
import { useCallback, useEffect, useRef, useState } from "react";
import { isWordKey, useWords, type Translate, type WordKey } from "../../i18n";
import { botsOf, type ActionResult, type BotList, type WorldAction, type WorldParts, type WorldScreen } from "../../worldState";

/** Where the answer is told: one line for each. */
export type Place = "bots" | "mode" | "cloudForm" | "mentorForm" | "key" | "models" | "test" | "reset" | "agent" | "powers" | "companions" | "puppets";

export interface Said {
	result: ActionResult;
	kind: WorldAction["kind"];
	/** Whom it was about. */
	name: string | null;
}

export interface Acts {
	parts: WorldParts;
	/** No button may be pressed now: another action runs, or the server is silent. */
	closed: boolean;
	/** The place whose action runs. */
	at: Place | null;
	said: Partial<Record<Place, Said>>;
	run: (place: Place, action: WorldAction, name?: string) => Promise<ActionResult | null>;
	/** When what is shown came: a switch holds its new side until the next look. */
	seen: number | null;
	/** null - not read yet. */
	bots: BotList | null;
	/** Why there is no fresh list; null - there is. */
	botsFailure: ActionResult | null;
}

const NO_PARTS: WorldParts = {};

/** `wantsBots` - a tab with the list of the bots is on view: it is read again with every look at the server and after every change. */
export function useActs(world: WorldScreen, wantsBots: boolean): Acts {
	const { act, ready, parts } = world;
	const [at, setAt] = useState<Place | null>(null);
	const [said, setSaid] = useState<Acts["said"]>({});
	const [bots, setBots] = useState<BotList | null>(null);
	const [botsFailure, setBotsFailure] = useState<ActionResult | null>(null);
	const running = useRef(false);
	const reading = useRef<Promise<void> | null>(null);
	const seen = world.settings.view?.at ?? null;

	useEffect(() => {
		if (!wantsBots || !ready || running.current || reading.current) {
			return;
		}
		reading.current = act({ kind: "bots" }).then((result) => {
			reading.current = null;
			if (result.kind === "rejected" && result.reason === "busy") {
				return;
			}
			const list = result.kind === "answered" && result.outcome.kind === "saved" ? botsOf(result.data) : null;
			if (list) {
				setBots(list);
			}
			setBotsFailure(list ? null : result);
		});
	}, [act, wantsBots, ready, seen]);

	// The world went away: its bots with it.
	const lives = parts !== null;
	useEffect(() => {
		if (!lives) {
			setBots(null);
			setBotsFailure(null);
			setSaid({});
		}
	}, [lives]);

	const run = useCallback(
		async (place: Place, action: WorldAction, name: string | null = null): Promise<ActionResult | null> => {
			if (running.current) {
				return null;
			}
			running.current = true;
			setAt(place);
			setSaid((all) => ({ ...all, [place]: undefined }));
			// The list being read is an action too, a short one: the press of the player waits for it instead of being refused.
			await reading.current;
			const { kind } = action;
			const result = await act(action);
			running.current = false;
			setAt(null);
			setSaid((all) => ({ ...all, [place]: { result, kind, name } }));
			return result;
		},
		[act],
	);

	return { parts: parts ?? NO_PARTS, closed: at !== null || !ready, at, said, run, seen, bots, botsFailure };
}

export function succeeded(result: ActionResult | null): boolean {
	return result?.kind === "answered" && result.outcome.kind === "saved";
}

export interface Words {
	text: string;
	tone: "tone-ok" | "tone-attention" | "tone-error" | "tone-quiet";
}

/** What came of an action; `good` - the words of a success. */
export function wordsOf(t: Translate, result: ActionResult, good: string): Words {
	if (result.kind === "rejected") {
		const reason = `author.reason.${result.reason}`;
		return { text: isWordKey(reason) ? t(reason) : t("mind.rejected", { details: result.reason }), tone: "tone-error" };
	}
	const { outcome, warning } = result;
	switch (outcome.kind) {
		case "saved":
			return warning === null ? { text: good, tone: "tone-ok" } : { text: t("mind.warning", { text: warning }), tone: "tone-attention" };
		case "refused":
			return {
				text: outcome.text.trim() === "" ? t("author.outcome.refusedSilent") : t("author.outcome.refused", { text: outcome.text }),
				tone: "tone-error",
			};
		case "notSent":
			return { text: t("author.outcome.notSent"), tone: "tone-attention" };
		default:
			return { text: t(`mind.outcome.${outcome.kind}`), tone: "tone-attention" };
	}
}

interface NoteProps {
	acts: Acts;
	place: Place;
	/** The words of a success; "" - what changed on the screen says enough. */
	good?: (said: Said) => string;
	doing?: WordKey;
	/** Other words for some answers; null - the usual ones. */
	other?: (said: Said) => Words | null;
	/** While there is nothing to tell. */
	children?: string;
}

/** The line beside the buttons of one place: what goes on, then what came of it. */
export function Note({ acts, place, good, doing = "mind.doing", other, children = "" }: NoteProps) {
	const { t } = useWords();
	const said = acts.said[place];
	let words: Words = { text: children, tone: "tone-quiet" };
	if (acts.at === place) {
		words = { text: t(doing), tone: "tone-quiet" };
	} else if (said) {
		words = other?.(said) ?? wordsOf(t, said.result, good ? good(said) : t("mind.done"));
	}
	return (
		<p className={`mind-note ${words.tone}`} role="status" title={words.text}>
			{words.text}
		</p>
	);
}

/**
 * A switch that changes only when the server has changed: the new side shows while the action runs and until the next look at the
 * server; after a refusal the old one is back.
 */
export function useHeld<T>(real: T, acts: Acts): { shown: T; hold: (value: T, action: () => Promise<ActionResult | null>) => void } {
	const [held, setHeld] = useState<{ value: T; until: number | null } | null>(null);
	const seen = useRef(acts.seen);
	seen.current = acts.seen;
	const valid = held !== null && (held.until === null || held.until === acts.seen);
	const hold = (value: T, action: () => Promise<ActionResult | null>) => {
		setHeld({ value, until: null });
		void action().then((result) => setHeld(succeeded(result) ? { value, until: seen.current } : null));
	};
	return { shown: valid ? held.value : real, hold };
}

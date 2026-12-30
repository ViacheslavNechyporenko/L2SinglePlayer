// What the blocks of the author's page have in common (ADR-2001): a text with code in it, an action with the line of its result, the
// part of the state an answer already brought, and a button that opens a page of the server in the browser.
import { useId, useRef, useState } from "react";
import { pageLook, pieces, resultLine, type ActionWords, type Line } from "../../authorPages";
import { translate, useWords, type Lang, type WordKey } from "../../i18n";
import type { Check, PageName } from "../../project";
import type { ActionResult, WorldAction, WorldParts, WorldScreen } from "../../worldState";

export function Text({ text }: { text: string }) {
	return pieces(text).map(({ text: piece, code }, index) => (code ? <code key={index}>{piece}</code> : <span key={index}>{piece}</span>));
}

/** An explanation of the author. */
export function About({ word }: { word: WordKey }) {
	const { t } = useWords();
	return (
		<p className="author-note">
			<Text text={t(word)} />
		</p>
	);
}

type Said = { kind: "doing"; word: WordKey } | { kind: "over"; result: ActionResult; words: ActionWords };

export interface Acting {
	/** The line of the last action, in the language of now. */
	line: (lang: Lang) => Line | null;
	clear: () => void;
	/** true - the server did it. */
	run: (action: WorldAction, doing: WordKey, words: ActionWords) => Promise<{ done: boolean; data: Record<string, unknown> | null }>;
}

/** The actions of one place on the page and what the last of them came to. */
export function useActing(world: WorldScreen): Acting {
	const [said, setSaid] = useState<Said | null>(null);
	return {
		line: (lang) => {
			if (!said) {
				return null;
			}
			return said.kind === "doing" ? { text: translate(lang, said.word), tone: "tone-quiet" } : resultLine(lang, said.result, said.words);
		},
		clear: () => setSaid(null),
		run: async (action, doing, words) => {
			setSaid({ kind: "doing", word: doing });
			const result = await world.act(action);
			setSaid({ kind: "over", result, words });
			const done = result.kind === "answered" && result.outcome.kind === "saved";
			return { done, data: result.kind === "answered" ? result.data : null };
		},
	};
}

/**
 * A part of the state. An answer to an action may bring the new one (`give`): it is shown at once, until the next look at the server.
 */
export function usePart<Name extends keyof WorldParts>(world: WorldScreen, name: Name): [WorldParts[Name], (data: Record<string, unknown> | null) => void] {
	const parts = useRef(world.parts);
	parts.current = world.parts;
	const [given, setGiven] = useState<{ part: WorldParts[Name]; over: WorldParts | null } | null>(null);
	const give = (data: Record<string, unknown> | null) => {
		const part = data?.[name];
		if (part && typeof part === "object") {
			setGiven({ part: part as WorldParts[Name], over: parts.current });
		}
	};
	return [given && given.over === world.parts ? given.part : world.parts?.[name], give];
}

/** Always there, so that a result moves nothing. */
export function ResultLine({ line, className = "" }: { line: Line | null; className?: string }) {
	return (
		<p className={`author-result ${className} ${line?.tone ?? ""}`} role="status">
			{line?.text ?? ""}
		</p>
	);
}

/** Opens a page of the game server in the browser; closed, with the reason under the mouse and for a screen reader, while it is not there. */
export function PageButton({ check, page, word, className = "" }: { check: Check; page: PageName; word: WordKey; className?: string }) {
	const { t } = useWords();
	const id = useId();
	const { data, refused, perform } = check;
	const pages = data?.pages;
	const { open, opens, why } = pageLook(pages?.state ?? null, check, page);
	const reason = t(why, pages ? { port: pages.port, name: pages.occupiedBy } : undefined);
	const failed = refused?.order.kind === "page" && refused.order.page === page ? refused.details : null;
	return (
		<span className={`page-button ${className}`}>
			<button
				type="button"
				className="secondary author-button"
				aria-disabled={!open}
				aria-describedby={id}
				title={reason}
				onClick={() => open && perform({ kind: "page", page })}
			>
				{t(opens ? "page.opening" : word)}
			</button>
			<span id={id} hidden>
				{reason}
			</span>
			{failed !== null && (
				<span className="tone-error" role="status">
					{t("page.refused", { details: failed })}
				</span>
			)}
		</span>
	);
}

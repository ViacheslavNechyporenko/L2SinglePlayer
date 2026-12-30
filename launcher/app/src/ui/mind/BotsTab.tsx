// The bots and their models: who is on the cloud now and what it costs, then all of them with a search. A press may cost money, so a
// row never moves under the mouse: see useSteady, and the upper block has one height (mind.css).
import { memo, useCallback, useDeferredValue, useEffect, useLayoutEffect, useRef, useState, type FocusEvent, type RefObject } from "react";
import { useWords, type Lang, type Translate } from "../../i18n";
import { countText, drawnRows, fitsSearch, MODEL_FILTERS, restSpent, ROW_HEIGHT, steadyRows, usdText, type ModelFilter } from "../../mind";
import type { BotLine, BotList, WorldAction } from "../../worldState";
import { Note, succeeded, wordsOf, type Acts } from "./acts";
import { Card, Head, Press } from "./pieces";

interface Steady {
	rows: BotLine[];
	/** On the element with the rows. */
	guard: { onPointerEnter: () => void; onPointerLeave: () => void; onFocus: (event: FocusEvent) => void; onBlur: () => void };
}

/** The rows stay in their places while the mouse or the keyboard is on them; `question` - another one brings a fresh list at once. */
function useSteady(all: BotLine[], question: string, fits: (bot: BotLine) => boolean): Steady {
	const [mouse, setMouse] = useState(false);
	const [keyboard, setKeyboard] = useState(false);
	const last = useRef<{ question: string; rows: BotLine[] } | null>(null);
	const held = (mouse || keyboard) && last.current?.question === question ? last.current.rows : null;
	const rows = steadyRows(held, all, fits);
	useEffect(() => {
		last.current = { question, rows };
	});
	return {
		rows,
		guard: {
			onPointerEnter: () => setMouse(true),
			onPointerLeave: () => {
				setMouse(false);
				// A row that was scrolled away took its focus with it without a word.
				setKeyboard(false);
			},
			onFocus: (event) => setKeyboard(event.target.matches(":focus-visible")),
			onBlur: () => setKeyboard(false),
		},
	};
}

/** A thousand rows are too many to draw at once: only those near the sight are, the rest is empty height. */
function useDrawn(count: number): { body: RefObject<HTMLTableSectionElement | null>; first: number; end: number } {
	const body = useRef<HTMLTableSectionElement>(null);
	const [[first, end], setDrawn] = useState<[number, number]>([0, 0]);
	useLayoutEffect(() => {
		const panel = body.current?.closest(".tab-panel-scroll");
		if (!panel) {
			return;
		}
		const look = () => {
			if (body.current) {
				const above = panel.getBoundingClientRect().top - body.current.getBoundingClientRect().top;
				const next = drawnRows(above, panel.clientHeight, count);
				setDrawn((now) => (now[0] === next[0] && now[1] === next[1] ? now : next));
			}
		};
		look();
		const size = new ResizeObserver(look);
		size.observe(panel);
		panel.addEventListener("scroll", look, { passive: true });
		return () => {
			size.disconnect();
			panel.removeEventListener("scroll", look);
		};
	}, [count]);
	return { body, first: Math.min(first, count), end: Math.min(end, count) };
}

type Change = (action: WorldAction, name: string) => void;

function ModelButton({ bot, t, change }: { bot: BotLine; t: Translate; change: Change }) {
	const word = t(bot.cloud ? "mind.bot.toLocal" : "mind.bot.toCloud");
	return (
		<Press
			look={bot.cloud ? "secondary" : "primary"}
			closed={false}
			label={t("mind.bot.of", { action: word, name: bot.name })}
			onPress={() => change({ kind: "botCloud", name: bot.name, cloud: !bot.cloud }, bot.name)}
		>
			{word}
		</Press>
	);
}

function restText(t: Translate, lang: Lang, list: BotList): string {
	const rest = restSpent(list);
	if (!rest) {
		return "";
	}
	const parts = rest.bots.map((bot) => t("mind.on.restBot", { name: bot.name, tokens: countText(lang, bot.dayTokens), usd: usdText(bot.dayUsd) }));
	if (rest.more > 0) {
		parts.push(t("mind.on.restMore", { count: rest.more }));
	}
	if (rest.tokens > 0) {
		parts.push(t("mind.on.restGone", { tokens: countText(lang, rest.tokens), usd: usdText(rest.usd) }));
	}
	return t("mind.on.rest", { list: parts.join("; ") });
}

function OnCloud({ acts, list, change }: { acts: Acts; list: BotList; change: Change }) {
	const { lang, t } = useWords();
	const { rows, guard } = useSteady(list.bots, "", (bot) => bot.cloud === true);
	const rest = restText(t, lang, list);
	return (
		<Card
			title={t("mind.on.title")}
			side={
				<>
					<Note
						acts={acts}
						place="bots"
						good={({ kind }) => (kind === "botsLocal" ? t("mind.on.cleared") : "")}
						other={({ result, name }) => {
							if (name === null || succeeded(result)) {
								return null;
							}
							const words = wordsOf(t, result, "");
							return { ...words, text: t("mind.bot.failed", { name, text: words.text }) };
						}}
					/>
					<Press look="danger" closed={acts.closed || list.clouds === 0} onPress={() => void acts.run("bots", { kind: "botsLocal" })}>
						{t("mind.on.clear")}
					</Press>
				</>
			}
		>
			<div className="mind-on">
				{rows.length === 0 ? (
					<p className="tone-quiet">{t("mind.on.nobody")}</p>
				) : (
					<table className="mind-table" aria-busy={acts.closed} {...guard}>
						<Head
							columns={[
								"mind.col.name",
								"mind.col.level",
								"mind.col.class",
								"mind.col.hourTokens",
								"mind.col.hourUsd",
								"mind.col.dayTokens",
								"mind.col.dayUsd",
								"mind.col.model",
								"mind.col.lead",
							]}
						/>
						<tbody>
							{rows.map((bot) => (
								<tr key={bot.name}>
									<td>{bot.name}</td>
									<td className="mind-num">{bot.level || ""}</td>
									<td>{bot.class}</td>
									<td className="mind-num">{countText(lang, bot.hourTokens)}</td>
									<td className="mind-num">{usdText(bot.hourUsd)}</td>
									<td className="mind-num">{countText(lang, bot.dayTokens)}</td>
									<td className="mind-num">{usdText(bot.dayUsd)}</td>
									<td>
										<ModelButton bot={bot} t={t} change={change} />
									</td>
									<td>
										{bot.cloud && (
											<Press
												closed={false}
												label={t("mind.bot.of", { action: t(bot.led ? "mind.bot.leave" : "mind.bot.lead"), name: bot.name })}
												onPress={() => change({ kind: "botLead", name: bot.name, lead: !bot.led }, bot.name)}
											>
												{t(bot.led ? "mind.bot.leave" : "mind.bot.lead")}
											</Press>
										)}
									</td>
								</tr>
							))}
						</tbody>
					</table>
				)}
				{rest && <p className="mind-small tone-quiet">{rest}</p>}
			</div>
		</Card>
	);
}

/** Drawn again only when something shown of the bot is new. */
const Row = memo(
	function Row({ bot, t, change }: { bot: BotLine; lang: Lang; t: Translate; change: Change }) {
		return (
			<tr className={bot.cloud ? "mind-row-on" : undefined}>
				<td>{bot.name}</td>
				<td className="mind-num">{bot.level || ""}</td>
				<td>{bot.class}</td>
				<td>{t(bot.cloud ? "mind.bot.cloud" : "mind.bot.local")}</td>
				<td>
					<ModelButton bot={bot} t={t} change={change} />
				</td>
			</tr>
		);
	},
	(a, b) =>
		a.lang === b.lang &&
		a.change === b.change &&
		a.bot.name === b.bot.name &&
		a.bot.level === b.bot.level &&
		a.bot.class === b.bot.class &&
		a.bot.cloud === b.bot.cloud,
);

interface RowsProps {
	list: BotList;
	query: string;
	filter: ModelFilter;
	closed: boolean;
	/** Why the list is not fresh; "" - it is. */
	failure: string;
	change: Change;
}

/** The rows follow the typed words a moment later: the field itself never waits for them. */
const Rows = memo(function Rows({ list, query, filter, closed, failure, change }: RowsProps) {
	const { lang, t } = useWords();
	const { rows, guard } = useSteady(list.bots, `${filter} ${query}`, (bot) => fitsSearch(bot, query, filter));
	const { body, first, end } = useDrawn(rows.length);
	return (
		<>
			<p className={`mind-found ${failure ? "tone-attention" : "tone-quiet"}`} role="status" title={failure}>
				{failure || t("mind.all.found", { shown: countText(lang, rows.length), all: countText(lang, list.bots.length) })}
			</p>
			{rows.length === 0 ? (
				<p className="mind-empty tone-quiet">{t(list.bots.length === 0 ? "mind.all.none" : "mind.all.notFound")}</p>
			) : (
				<table className="mind-table mind-all" aria-busy={closed} aria-rowcount={rows.length + 1} {...guard}>
					<Head columns={["mind.col.name", "mind.col.level", "mind.col.class", "mind.col.now", "mind.col.switch"]} />
					<tbody ref={body}>
						{first > 0 && <tr aria-hidden="true" style={{ height: first * ROW_HEIGHT }} />}
						{rows.slice(first, end).map((bot) => (
							<Row key={bot.name} bot={bot} lang={lang} t={t} change={change} />
						))}
						{end < rows.length && <tr aria-hidden="true" style={{ height: (rows.length - end) * ROW_HEIGHT }} />}
					</tbody>
				</table>
			)}
		</>
	);
});

export function BotsTab({ acts }: { acts: Acts }) {
	const { t } = useWords();
	const [query, setQuery] = useState("");
	const [filter, setFilter] = useState<ModelFilter>("all");
	const typed = useDeferredValue(query);
	const { bots: list, botsFailure, run } = acts;
	const closed = useRef(acts.closed);
	closed.current = acts.closed;
	const change = useCallback<Change>((action, name) => void (closed.current || run("bots", action, name)), [run]);

	const failure = botsFailure && wordsOf(t, botsFailure, t("mind.all.noList"));
	if (!list) {
		return (
			<section className="panel">
				<p className={failure ? "tone-attention" : "tone-quiet"} role="status">
					{failure ? failure.text : t("mind.all.loading")}
				</p>
			</section>
		);
	}
	return (
		<>
			<OnCloud acts={acts} list={list} change={change} />
			<Card title={t("mind.all.title")}>
				<details className="mind-about">
					<summary>{t("mind.all.about")}</summary>
					<p>{t("mind.all.about.what")}</p>
					<p>{t("mind.all.about.lead")}</p>
					<p>{t("mind.all.about.companions")}</p>
				</details>
				<div className="mind-find">
					<input
						type="search"
						className="setting-input"
						autoComplete="off"
						spellCheck={false}
						placeholder={t("mind.all.search")}
						aria-label={t("mind.all.search")}
						value={query}
						onChange={(event) => setQuery(event.currentTarget.value)}
					/>
					<select
						className="setting-select"
						aria-label={t("mind.all.filter")}
						value={filter}
						onChange={(event) => setFilter(MODEL_FILTERS.find((one) => one === event.currentTarget.value) ?? "all")}
					>
						{MODEL_FILTERS.map((one) => (
							<option key={one} value={one}>
								{t(`mind.all.filter.${one}`)}
							</option>
						))}
					</select>
				</div>
				<Rows list={list} query={typed} filter={filter} closed={acts.closed} failure={failure?.text ?? ""} change={change} />
			</Card>
		</>
	);
}

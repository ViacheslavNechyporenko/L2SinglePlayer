// "Repair" on the page "Diagnostics" (ADR-2011): the course of a repair and its end, and the works that can be begun.
import { useId, useState } from "react";
import { useWords, type Lang, type Translate } from "../i18n";
import type { Check, ProjectState, RepairWork, Setup } from "../project";
import { copyParts, isRepair, mayBegin, orderOfRow, questionOfRepair, rowsOf, wayOf, workOf, type Row, type Way } from "../repair";
import { serverJob } from "../setup";
import { CourseCard, EndCard, NotBegun } from "./Course";
import { WIZARD_FILE } from "./files";
import { Icon } from "./icons";
import { Question } from "./Question";

/** "28 декабря 2026 г. в 13:15, 1,2 ГБ", by the clock of this computer; null - the copy says neither. */
function copyWords(setup: Setup, lang: Lang, t: Translate, from: boolean): string | null {
	const format = new Intl.DateTimeFormat(lang, { dateStyle: "long", timeStyle: "short" });
	return (
		setup.repair.copy &&
		copyParts(setup.repair.copy, {
			date: (time) => (from ? t("repair.return.from", { date: format.format(time) }) : format.format(time)),
			size: (word, size) => t(word, { size }),
		})
	);
}

interface RowProps {
	check: Check;
	setup: Setup;
	row: Row;
	way: Way;
	onPress: () => void;
}

function RepairRow({ check: { busy, perform }, setup, row, way, onPress }: RowProps) {
	const { lang, t } = useWords();
	const id = useId();
	const { work, title, about, time, press, button, closed, second, version, warning } = row;
	const what = work === "return" ? copyWords(setup, lang, t, true) : null;
	const open = mayBegin(way, busy, closed);
	const free = mayBegin(way, busy);
	return (
		<li className="repair-row">
			<h3>{what ? t("repair.return.of", { what }) : t(title)}</h3>
			{about.map((word) => (
				<p key={word}>{t(word, { version })}</p>
			))}
			{time && !closed && <p>{t(time.word, { minutes: time.minutes })}</p>}
			{warning && (
				<p className="line tone-attention">
					<Icon name="attention" size={20} />
					<span>{t(warning)}</span>
				</p>
			)}
			{/* While the world works there are no buttons: the block offers to put it to sleep. */}
			{way.kind !== "sleep" && (
				<div className="actions repair-actions">
					<button type="button" className="secondary action" aria-disabled={!open} aria-describedby={closed ? `${id}-note` : undefined} onClick={() => open && onPress()}>
						{(closed || way.kind === "closed") && <Icon name="lock" size={20} />}
						<span>{t(button)}</span>
					</button>
					{press === "window" && (
						<button type="button" className="quiet-link" aria-disabled={!free} onClick={() => free && perform({ kind: "databaseWindow", window: "password" })}>
							{t("repair.access.password")}
						</button>
					)}
					{second && (
						<button type="button" className="secondary action" aria-disabled={!free} onClick={() => free && perform({ kind: "repair", work: second.work })}>
							<span>{t(second.button)}</span>
						</button>
					)}
				</div>
			)}
			{closed && (
				<p id={`${id}-note`} className="tone-attention">
					{t(closed, { file: WIZARD_FILE, folder: setup.repair.copyFolder })}
				</p>
			)}
		</li>
	);
}

/** What stands in the way of all the works, once for the whole block. */
function WayLine({ check: { busy, perform }, way }: { check: Check; way: Way }) {
	const { t } = useWords();
	if (way.kind === "open") {
		return null;
	}
	if (way.kind === "closed") {
		return <p className="tone-attention">{t(way.word)}</p>;
	}
	const open = busy === null;
	return (
		<>
			<p className="tone-attention">{t("repair.sleepFirst")}</p>
			<button type="button" className="secondary action" aria-disabled={!open} onClick={() => open && perform({ kind: "sleep", close: false })}>
				{busy === "sleep" && <Icon name="checking" size={20} />}
				<span>{t("sleep.sleep")}</span>
			</button>
		</>
	);
}

/** Why the last press did nothing. */
function Refusal({ check: { refused, setupFailure } }: { check: Check }) {
	const { t } = useWords();
	const kind = refused?.order.kind;
	const isOurs = kind === "repair" || kind === "databaseWindow" || kind === "setupLog";
	return (
		<div role="status" className="setup-lines">
			{refused && isOurs && <p className="tone-error">{t("repair.refused", { details: refused.details })}</p>}
			{setupFailure && (setupFailure.of === "repair" || setupFailure.of === "databaseWindow") && <NotBegun failure={setupFailure} />}
		</div>
	);
}

interface Props {
	check: Check;
	state: ProjectState;
	setup: Setup;
	/** The way of the button on Home, and Home itself. */
	onWake: () => void;
}

export function Repair({ check, state, setup, onWake }: Props) {
	const { lang, t } = useWords();
	const [asked, setAsked] = useState<"reset" | "return" | null>(null);
	const { perform } = check;
	const { repair, last } = setup;
	const job = serverJob(setup);
	const way = wayOf({ setup, sleep: state.sleep });
	const begin = (work: RepairWork) => perform({ kind: "repair", work });
	const ask = asked && questionOfRepair(asked, repair, copyWords(setup, lang, t, false));

	/** One that has not touched the world is asked about once more. */
	const repeat = () => {
		if (last && isRepair(last.kind)) {
			const work = workOf({ ...last, kind: last.kind });
			if ((work === "reset" || work === "return") && repair.pending !== work) {
				setAsked(work);
			} else {
				begin(work);
			}
		}
	};

	if (job && isRepair(job.kind)) {
		return <CourseCard check={check} state={state} job={job} onWake={onWake} />;
	}
	return (
		<>
			{last && isRepair(last.kind) && (
				<EndCard check={check} state={state} setup={setup} last={last} picked={null} main copy={copyWords(setup, lang, t, false)} onRepeat={repeat} onWake={onWake} />
			)}
			<section className="panel repair">
				<h2>{t("repair.title")}</h2>
				<Refusal check={check} />
				<WayLine check={check} way={way} />
				<ul>
					{rowsOf(repair, state.projectVersion).map((row) => (
						<RepairRow
							key={row.work}
							check={check}
							setup={setup}
							row={row}
							way={way}
							onPress={() => (row.press === "ask" && (row.work === "reset" || row.work === "return") ? setAsked(row.work) : perform(orderOfRow(row)))}
						/>
					))}
				</ul>
			</section>
			{asked && ask && (
				<Question
					icon="attention"
					title={t(ask.title)}
					stay={t("setup.ask.stay")}
					go={t(ask.go)}
					onGo={(close) => {
						begin(asked);
						close();
					}}
					onClosed={() => setAsked(null)}
				>
					{ask.lines.map(({ word, args, tone }) => (
						<p key={word} className={tone === "attention" ? "repair-warning tone-attention" : undefined}>
							{t(word, args)}
						</p>
					))}
				</Question>
			)}
		</>
	);
}

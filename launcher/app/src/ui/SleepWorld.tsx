import { useRef } from "react";
import { useWords, type WordKey } from "../i18n";
import type { Check, Order, Sleep, SleepQuestion } from "../project";
import { courseOf, questionOf, sleepButtons, sleepLines, type Line, type Press } from "../sleep";
import { Icon } from "./icons";
import { Question } from "./Question";

function Lines({ lines }: { lines: Line[] }) {
	const { t } = useWords();
	return lines.map(({ word, args, tone }) => (
		<p key={word} className={tone === "quiet" ? undefined : `tone-${tone}`}>
			{t(word, args)}
		</p>
	));
}

/** The buttons under the main one: to put the world to sleep, to restart it, to cancel the countdown. */
export function SleepButtons({ check: { data, busy, perform } }: { check: Check }) {
	const { t } = useWords();
	const { sleep, restart, cancel } = sleepButtons(data?.sleep ?? null, busy);
	const button = (press: Press, word: WordKey, order: Order) =>
		press && (
			// Not `disabled`: it would lose the focus of the keyboard at the very press.
			<button type="button" className="secondary action" aria-disabled={press !== "open"} onClick={() => press === "open" && perform(order)}>
				{busy === order.kind && <Icon name="checking" size={20} />}
				<span>{t(word)}</span>
			</button>
		);
	if (!sleep && !restart && !cancel) {
		return null;
	}
	return (
		<div className="sleep-buttons">
			{button(cancel, "sleep.cancel", { kind: "cancelStop" })}
			{button(sleep, "sleep.sleep", { kind: "sleep", close: false })}
			{button(restart, "sleep.restart", { kind: "restart" })}
		</div>
	);
}

const SLEEP_ORDERS: Order["kind"][] = ["sleep", "restart", "cancelStop", "answerStuck", "keepOpen"];

/** What goes on with the sleep of the world and how the last one ended. */
export function SleepReason({ check: { data, refused } }: { check: Check }) {
	const { t } = useWords();
	const failed = refused && SLEEP_ORDERS.includes(refused.order.kind);
	return (
		<>
			{failed && <p className="tone-error">{t("sleep.error", { details: refused.details })}</p>}
			{data && <Lines lines={sleepLines(data)} />}
		</>
	);
}

interface StuckProps {
	question: SleepQuestion;
	kind: Sleep["kind"];
	onAnswer: (force: boolean) => void;
}

/** The game server does not end. Esc is "wait more". */
export function StuckQuestion({ question, kind, onAnswer }: StuckProps) {
	const { t } = useWords();
	const force = useRef(false);
	const { title, lines } = questionOf(question, kind);
	return (
		<Question
			icon="attention"
			title={t(title)}
			stay={t("sleep.wait")}
			go={t("sleep.force")}
			onGo={(close) => {
				force.current = true;
				close();
			}}
			onClosed={() => onAnswer(force.current)}
		>
			<Lines lines={lines} />
		</Question>
	);
}

interface ClosingProps {
	sleep: Sleep;
	/** Nothing may be pressed: a command is on its way. */
	waits: boolean;
	onKeepOpen: () => void;
	onCancel: () => void;
}

/** "Put to sleep and close" is on its way: the launcher closes itself at the end. Esc leaves the launcher open, the world goes on. */
export function SleepAndClose({ sleep, waits, onKeepOpen, onCancel }: ClosingProps) {
	const { t } = useWords();
	const cancel = sleep.canCancel ? { go: t("sleep.cancel"), onGo: () => onCancel() } : {};
	return (
		<Question icon="world" title={t("sleep.closing.title")} stay={t("sleep.closing.keepOpen")} {...cancel} waits={waits} onClosed={onKeepOpen}>
			<div role="status">
				<Lines lines={courseOf(sleep)} />
			</div>
			<p>{t("sleep.closing.text")}</p>
		</Question>
	);
}

import { useEffect, useId, useState } from "react";
import { useWords, type WordKey } from "../i18n";
import type { Check, LlmSlots } from "../project";
import { differsWord, fileChoice, mayApplySlots, nowWord, shortageWord, SLOTS_CHOICES, type SlotsChoice } from "../slots";
import { Icon } from "./icons";

const ABOUT: Record<SlotsChoice, { name: WordKey; about: WordKey }> = {
	2: { name: "slots.two", about: "slots.two.about" },
	1: { name: "slots.one", about: "slots.one.about" },
};

/** Why nothing changed, in the words of the launcher; the words of the step are in the details. */
function Failure({ check: { refused, slotsFailure } }: { check: Check }) {
	const { t } = useWords();
	const refusedHere = refused?.order.kind === "setSlots" ? refused : null;
	// "closed" - the card itself says what stands in the way.
	if (!refusedHere && (!slotsFailure || slotsFailure.kind === "closed")) {
		return null;
	}
	const kind = slotsFailure?.kind;
	const details = refusedHere ? refusedHere.details : slotsFailure?.details;
	return (
		<div className="step-failure">
			<p className="tone-error">{t(kind === "timedOut" ? "memory.timedOut" : kind === "notStarted" ? "memory.notStarted" : "slots.failed")}</p>
			{details && (
				<details>
					<summary>{t("diag.errorDetails")}</summary>
					<p className="path">{details}</p>
				</details>
			)}
		</div>
	);
}

/** How many slots the bot AI model keeps (llm\slots_4b.txt; step 30 writes it). Works from the next start of the models. */
export function LlmSlotsCard({ check, slots }: { check: Check; slots: LlmSlots }) {
	const { t } = useWords();
	const id = useId();
	const { busy, perform } = check;
	const [picked, setPicked] = useState<SlotsChoice | null>(null);
	const inFile = fileChoice(slots);
	const changing = busy === "setSlots";
	const closed = slots.locked !== null || busy !== null;
	const choice = picked ?? inFile;
	const mayApply = mayApplySlots(slots, choice, busy);
	const own = slots.setting.kind === "own" ? slots.setting.text : "";

	// What the file says is chosen again after every change of it, whoever made it.
	useEffect(() => setPicked(null), [inFile, own]);

	const differs = differsWord(slots);
	const shortage = shortageWord(slots);
	return (
		<section className="panel card">
			<h2 id={`${id}-title`}>
				<Icon name="mind" size={28} />
				<span>{t("slots.title")}</span>
			</h2>
			<p className="memory-now" role="status">
				<strong>{t(nowWord(slots), { value: own })}</strong>
				{differs && <span>{t(differs, { count: slots.running })}</span>}
			</p>
			{shortage && (
				<p className="line tone-attention">
					<Icon name="attention" size={20} />
					<span>{t(shortage)}</span>
				</p>
			)}
			<div className="choices choices-two" role="radiogroup" aria-labelledby={`${id}-title`} aria-describedby={`${id}-note`}>
				{SLOTS_CHOICES.map((count) => (
					<label key={count} className={`choice ${closed ? "choice-closed" : ""}`}>
						{/* Not `disabled`: it would lose the focus of the keyboard while a step runs. */}
						<input type="radio" name={id} checked={count === choice} aria-disabled={closed} onChange={() => closed || setPicked(count)} />
						<span className="choice-size">{t(ABOUT[count].name)}</span>
						<span className="choice-bots">{t(ABOUT[count].about)}</span>
						<span className="choice-mark">{count === inFile ? t("slots.current") : ""}</span>
					</label>
				))}
			</div>
			<div className="actions">
				<button
					type="button"
					className="primary action"
					aria-disabled={!mayApply}
					aria-describedby={`${id}-note`}
					onClick={() => mayApply && choice !== null && perform({ kind: "setSlots", slots: choice })}
				>
					{(changing || slots.locked) && <Icon name={changing ? "checking" : "lock"} size={20} />}
					<span>{t(changing ? "memory.applying" : "memory.apply")}</span>
				</button>
				<p id={`${id}-note`} className="action-note">
					{t(slots.locked && !changing ? `slots.locked.${slots.locked}` : "slots.later")}
				</p>
			</div>
			<Failure check={check} />
		</section>
	);
}

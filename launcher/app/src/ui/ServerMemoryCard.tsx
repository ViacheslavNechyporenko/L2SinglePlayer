import { useEffect, useId, useRef, useState } from "react";
import { changesMemory } from "../button";
import { useWords } from "../i18n";
import { currentVariant, roundGb, wholeGb } from "../memory";
import type { Check, ServerMemory, Variant } from "../project";
import { Icon } from "./icons";

interface ChoiceProps {
	variant: Variant;
	current: boolean;
	checked: boolean;
	/** Nothing can be chosen now. */
	closed: boolean;
	group: string;
	onPick: () => void;
}

/** A native radio button: the arrows of the keyboard go from one to another. */
function Choice({ variant: { gb, bots, available, advised }, current, checked, closed, group, onPick }: ChoiceProps) {
	const { t } = useWords();
	const open = available && !closed;
	return (
		<label className={`choice ${open ? "" : "choice-closed"}`}>
			{/* Not `disabled`: it would lose the focus of the keyboard when the world wakes. */}
			<input type="radio" name={group} checked={checked} aria-disabled={!open} onChange={() => open && onPick()} />
			<span className="choice-size">{t("memory.size", { gb })}</span>
			<span className="choice-bots">{t("memory.bots", { count: bots })}</span>
			<span className="choice-mark">
				{[current && t("memory.current"), available ? advised && t("memory.advised") : t("memory.tooMuch")].filter(Boolean).join(" · ")}
			</span>
		</label>
	);
}

/** Why nothing changed, in the words of the launcher; the words of the step are in the details. */
function Failure({ check: { refused, stepFailure } }: { check: Check }) {
	const { t } = useWords();
	const details = refused && changesMemory(refused.order.kind) ? refused.details : stepFailure?.details;
	// "closed" - the card itself says what stands in the way.
	const failed = (refused && changesMemory(refused.order.kind)) || (stepFailure && stepFailure.kind !== "closed");
	if (!failed) {
		return null;
	}
	const kind = stepFailure?.kind;
	return (
		<div className="step-failure">
			<p className="tone-error">{t(kind === "timedOut" || kind === "notStarted" ? `memory.${kind}` : "memory.failed")}</p>
			{details && (
				<details>
					<summary>{t("diag.errorDetails")}</summary>
					<p className="path">{details}</p>
				</details>
			)}
		</div>
	);
}

export function ServerMemoryCard({ check, memory }: { check: Check; memory: ServerMemory }) {
	const { t } = useWords();
	const id = useId();
	const { limit, total, variants, canUndo, outOfMemory, locked } = memory;
	const { busy, perform } = check;
	const [picked, setPicked] = useState<number | null>(null);
	const apply = useRef<HTMLButtonElement>(null);
	const undone = useRef(false);
	const current = currentVariant(memory);
	const changing = changesMemory(busy);
	const closed = locked !== null || busy !== null;
	const choice = picked ?? current?.gb ?? null;
	const mayApply = !closed && choice !== null && choice !== current?.gb;

	// What the file says is chosen again after every change of it, whoever made it.
	const size = limit.kind === "set" ? limit.bytes : null;
	useEffect(() => setPicked(null), [size]);

	useEffect(() => {
		// The button "back as it was" is gone, and the focus was on it.
		if (undone.current && !canUndo) {
			apply.current?.focus();
		}
		undone.current = false;
	}, [canUndo]);

	const now = limit.kind === "set" ? t("memory.now", { gb: roundGb(limit.bytes) }) : t(`memory.now.${limit.kind}`);
	return (
		<section className="panel card">
			<h2 id={`${id}-title`}>
				<Icon name="settings" size={28} />
				<span>{t("memory.title")}</span>
			</h2>
			<p>{t("memory.about")}</p>
			<p className="memory-now" role="status">
				<strong>{now}</strong>
				{total !== null && <span>{t("memory.computer", { gb: wholeGb(total) })}</span>}
			</p>
			{outOfMemory && (
				<p className="line tone-attention">
					<Icon name="attention" size={20} />
					<span>{t("memory.ranOut")}</span>
				</p>
			)}
			<div className="choices" role="radiogroup" aria-labelledby={`${id}-title`} aria-describedby={`${id}-note`}>
				{variants.map((variant) => (
					<Choice
						key={variant.gb}
						variant={variant}
						current={variant.gb === current?.gb}
						checked={variant.gb === choice}
						closed={closed}
						group={id}
						onPick={() => setPicked(variant.gb)}
					/>
				))}
			</div>
			<div className="actions">
				<button
					ref={apply}
					type="button"
					className="primary action"
					aria-disabled={!mayApply}
					aria-describedby={`${id}-note`}
					onClick={() => mayApply && perform({ kind: "setMemory", variant: variants.findIndex(({ gb }) => gb === choice) })}
				>
					{(changing || locked) && <Icon name={changing ? "checking" : "lock"} size={20} />}
					<span>{t(changing ? "memory.applying" : "memory.apply")}</span>
				</button>
				{canUndo && (
					<button
						type="button"
						className="secondary action"
						aria-disabled={closed}
						onClick={() => {
							if (!closed) {
								undone.current = true;
								perform({ kind: "undoMemory" });
							}
						}}
					>
						<span>{t("memory.undo")}</span>
					</button>
				)}
				<p id={`${id}-note`} className="action-note">
					{t(locked && !changing ? `memory.locked.${locked}` : "memory.later")}
				</p>
			</div>
			<Failure check={check} />
		</section>
	);
}

// How many bots settle the world and how fast: one for the tick of the page "Setup" and for the window of Home. The rules - src\population.ts.
import { useId } from "react";
import { useWords, type Lang, type Translate } from "../i18n";
import { botsOf, FIELDS, fieldsOf, howOf, isShort, LIMITS, minutesOf, NOBODY, numberOf, offers, PACES, spanOf, UNKNOWN_MOST, wavesOf, type Choice, type Over, type Waves } from "../population";
import type { ServerMemory } from "../project";
import { Icon } from "./icons";

/** "60 bots in about 2 hours"; over the bots that are there - how many of them are new. */
export function sumOf(order: Waves, there: number, t: Translate, lang: Lang): string {
	const time = spanOf(minutesOf(order, there), lang).map(({ word, args }) => t(word, args));
	return t(there > 0 ? "population.sum.more" : "population.sum", { bots: order.bots, more: order.bots - there, time: time.join(" ") });
}

interface Props {
	choice: Choice;
	/** About how many bots the memory of the server carries; null - not known. */
	most: number | null;
	/** The sizes of it: a closed number says which of them it needs. */
	memory: ServerMemory | null;
	/** To the card of the memory on "Settings". */
	onMemory: () => void;
	/** The bots of the world already. */
	over?: Over;
	/** Another press is on its way. */
	closed: boolean;
	onChoice: (choice: Choice) => void;
}

export function PopulationChoice({ choice, most, memory, onMemory, over = NOBODY, closed, onChoice }: Props) {
	const { t, lang } = useWords();
	const id = useId();
	const { there, above } = over;
	const bots = botsOf(choice, most, above);
	const order = wavesOf(choice, most, over);
	const how = order && howOf(order, there);
	const short = isShort(most);
	const numbers = offers(choice, most, above, memory?.variants ?? []);
	// Before the installation there is no file of the server to change: the memory is added after it.
	const installed = memory?.limit.kind === "set";
	const few = bots === null && above === 0 ? "population.memoryNone" : installed ? "population.memory" : "population.memory.new";
	const choices = numbers.length > 0 && (
		<>
			<p id={`${id}-bots`} className="population-name">
				{t(above > 0 ? "population.bots.more" : "population.bots")}
				{above > 0 && <span className="tone-quiet"> {t(above > there ? "population.now.goes" : "population.now", { there, above })}</span>}
			</p>
			<div className="choices population-choices population-counts" role="radiogroup" aria-labelledby={`${id}-bots`} aria-describedby={short ? `${id}-memory` : undefined}>
				{numbers.map(({ bots: count, gb }) => {
					const locked = closed || gb !== null;
					return (
						<label key={count} className={`choice ${locked ? "choice-closed" : ""}`}>
							{/* Not `disabled`: it would lose the focus of the keyboard. */}
							<input type="radio" name={`${id}-bots`} checked={count === bots} aria-disabled={locked} onChange={() => locked || onChoice({ ...choice, bots: count })} />
							<span className="choice-size">{count}</span>
							{gb !== null && <span className="choice-needs">{t("population.needs", { gb })}</span>}
						</label>
					);
				})}
			</div>
		</>
	);
	const why = (short || bots === null) && (
		<p id={`${id}-memory`} className="tone-quiet">
			{t(few, { most: most ?? UNKNOWN_MOST })}{" "}
			{installed && (
				<button type="button" className="quiet-link" onClick={onMemory}>
					{t("population.memory.open")}
				</button>
			)}
		</p>
	);
	if (bots === null) {
		return (
			<div className="population-choice">
				{choices}
				{why}
			</div>
		);
	}
	const typed = fieldsOf(choice, bots, there);
	return (
		<div className="population-choice">
			{choices}
			{why}
			<p id={`${id}-pace`} className="population-name">
				{t("population.pace")}
			</p>
			<div className="choices population-choices" role="radiogroup" aria-labelledby={`${id}-pace`} aria-describedby={`${id}-sum`}>
				{PACES.map((pace) => (
					<label key={pace} className={`choice ${closed ? "choice-closed" : ""}`}>
						<input type="radio" name={`${id}-pace`} checked={pace === choice.pace} aria-disabled={closed} onChange={() => closed || onChoice({ ...choice, pace })} />
						<span className="choice-size">{t(`population.pace.${pace}`)}</span>
					</label>
				))}
			</div>
			{choice.pace === "own" && (
				<div className="population-fields">
					{FIELDS.map((field) => {
						const wrong = numberOf(field, typed[field]) === null;
						const note = `${id}-${field}`;
						return (
							<label key={field} className="population-field">
								<span>{t(`population.field.${field}`)}</span>
								<input
									className="setting-input"
									inputMode="numeric"
									autoComplete="off"
									spellCheck={false}
									maxLength={4}
									readOnly={closed}
									value={typed[field]}
									aria-invalid={wrong}
									aria-describedby={note}
									onChange={({ currentTarget }) => onChoice({ ...choice, own: { ...typed, [field]: currentTarget.value } })}
								/>
								<small id={note} className={`line ${wrong ? "tone-attention" : "tone-quiet"}`}>
									{wrong && <Icon name="attention" size={16} />}
									<span>{t(wrong ? "population.field.wrong" : "population.field.range", { ...LIMITS[field] })}</span>
								</small>
							</label>
						);
					})}
				</div>
			)}
			{/* With a wrong number there is nothing to promise; the hint at its field says why. */}
			<p id={`${id}-sum`} className="population-sum" role="status">
				{order && how && (
					<>
						<strong>{sumOf(order, there, t, lang)}.</strong> <span className="tone-quiet">{t(how.word, how.args)}</span>
					</>
				)}
			</p>
		</div>
	);
}

// The bots that settle the world: the tick of the page "Setup", and on Home their line, the window of the choice and the question before they
// are stopped. The rules - src\population.ts.
import { useEffect, useId, useState } from "react";
import { useWords } from "../i18n";
import { botsOf, choiceOf, FIRST_CHOICE, homePopulation, mayOrder, mayStop, NOBODY, wavesOf, type Choice, type PopulationButton, type PopulationView } from "../population";
import type { Check, ServerMemory } from "../project";
import { Icon } from "./icons";
import { PopulationChoice, sumOf } from "./PopulationChoice";
import { Question } from "./Question";

interface TickProps {
	view: PopulationView;
	memory: ServerMemory | null;
	onMemory: () => void;
	takes: boolean;
	choice: Choice;
	closed: boolean;
	onTake: (takes: boolean) => void;
	onChoice: (choice: Choice) => void;
}

/** Whether "Install" settles the world too. */
export function PopulationTick({ view: { most }, memory, onMemory, takes, choice, closed, onTake, onChoice }: TickProps) {
	const { t } = useWords();
	const id = useId();
	// The memory of the server carries nobody: there is nothing to order.
	const none = botsOf(choice, most) === null;
	const locked = closed || none;
	const on = takes && !none;
	return (
		<div className="llm-tick">
			<label className="check">
				{/* Not `disabled`: it would lose the focus of the keyboard at the very press of "Install". */}
				<input type="checkbox" checked={on} aria-disabled={locked} aria-describedby={`${id}-about`} onChange={({ target }) => locked || onTake(target.checked)} />
				<span>{t("population.tick")}</span>
			</label>
			<div className="llm-about">
				<p id={`${id}-about`} className="tone-quiet">
					{t(none ? "population.memoryNone" : on ? "population.about" : "population.later")}
				</p>
				{on && <PopulationChoice choice={choice} most={most} memory={memory} onMemory={onMemory} closed={closed} onChoice={onChoice} />}
			</div>
		</div>
	);
}

/** The window of the choice: a new order, more bots than there are, or another order instead of that nobody has come by yet. */
function PopulationWindow({ check: { data, busy, perform }, onMemory, onClosed }: { check: Check; onMemory: () => void; onClosed: () => void }) {
	const { t } = useWords();
	const view = data?.population ?? null;
	const ordered = view?.state.kind === "ordered" || view?.state.kind === "waiting" ? view.state.order : null;
	const over = view ?? NOBODY;
	const more = over.above > 0;
	const [choice, setChoice] = useState<Choice>(() => (ordered ? choiceOf(ordered, over.there) : FIRST_CHOICE));
	const most = view?.most ?? null;
	const waves = wavesOf(choice, most, over);
	const closed = busy !== null || view?.work != null || view?.locked != null;
	// The window goes first: over the page "Settings" it would let nothing be pressed.
	const toMemory = () => {
		onClosed();
		onMemory();
	};
	return (
		<Question
			icon="world"
			title={t(ordered ? "population.window.change" : more ? "population.more" : "population.window.title")}
			stay={t("population.window.stay")}
			go={t(ordered ? "population.window.save" : more ? "population.more.go" : "population.go")}
			form
			waits={closed || waves === null}
			onGo={(close) => {
				if (waves) {
					perform({ kind: "orderPopulation", waves });
					close();
				}
			}}
			onClosed={onClosed}
		>
			<PopulationChoice choice={choice} most={most} memory={data?.serverMemory ?? null} onMemory={toMemory} over={over} closed={closed} onChoice={setChoice} />
			{/* With nothing to order there is only the word about the memory. */}
			{botsOf(choice, most, over.above) !== null && <p className="tone-quiet">{t(more ? "population.about.more" : "population.about")}</p>}
		</Question>
	);
}

function StopQuestion({ check: { data, busy, perform }, onClosed }: { check: Check; onClosed: () => void }) {
	const { t } = useWords();
	return (
		<Question
			icon="world"
			title={t("population.ask.title")}
			stay={t("population.ask.no")}
			go={t("population.stop")}
			waits={busy !== null}
			onGo={(close) => {
				perform({ kind: "cancelPopulation" });
				close();
			}}
			onClosed={onClosed}
		>
			<p>{t("population.ask.stay")}</p>
			<p>{t(data?.population?.adds ? "population.ask.more" : "population.ask.again")}</p>
		</Question>
	);
}

/** The day is not named: a time further away than this is not said. */
const DAY_MS = 86_400_000;

/** Home: one line and its buttons, so that the window need not grow. */
export function PopulationBlock({ check, onMemory }: { check: Check; onMemory: () => void }) {
	const { t, lang } = useWords();
	const id = useId();
	const [asked, setAsked] = useState<"choice" | "stop" | null>(null);
	const { data, busy, refused, pressFailure, perform } = check;
	const kind = refused?.order.kind;
	const ours = kind === "orderPopulation" || kind === "cancelPopulation";
	const pressed = pressFailure?.of === "orderPopulation" || pressFailure?.of === "cancelPopulation" ? pressFailure : null;
	const shown = data && homePopulation(data, busy, ours ? refused : null, pressed);
	const view = data?.population ?? null;
	const goes = view?.state.kind === "goes" ? view.state : null;
	const over = shown === null || (asked === "choice" ? !mayOrder(view) : asked === "stop" && !mayStop(view));
	// The player has entered the game while the window stood open, or the bots have all come: its buttons would do nothing.
	useEffect(() => {
		if (over) {
			setAsked(null);
		}
	}, [over]);
	if (!shown || !data) {
		return null;
	}
	const { order, lines, details, buttons, mark } = shown;
	const left = goes && data.verdict.world === "running" ? goes.end - data.checkedAt : 0;
	const till = goes && left > 0 && left < DAY_MS ? new Date(goes.end).toLocaleTimeString(lang, { hour: "2-digit", minute: "2-digit" }) : null;
	const press = (act: PopulationButton["act"]) => {
		if (act === "cancel") {
			perform({ kind: "cancelPopulation" });
		} else {
			setAsked(act === "stop" ? "stop" : "choice");
		}
	};
	return (
		<>
			<div className="home-update home-population">
				<p id={id} role="status">
					{order && <span>{t("population.ordered", { what: sumOf(order, view?.there ?? 0, t, lang) })} </span>}
					{lines.map(({ word, args, tone }) => (
						<span key={word} className={tone === "quiet" ? undefined : `tone-${tone}`}>
							{t(word, args)}{" "}
						</span>
					))}
					{till && <span>{t("population.goes.till", { time: till })}</span>}
				</p>
				{buttons.map(({ act, word }) => (
					// Not `disabled`, as above.
					<button key={act} type="button" className="secondary action" aria-disabled={mark !== null} aria-describedby={id} onClick={() => mark === null && press(act)}>
						{(mark === "wait" || mark === "lock") && <Icon name={mark === "wait" ? "checking" : "lock"} size={20} />}
						<span>{t(word)}</span>
					</button>
				))}
			</div>
			{details && <p className="path setup-details home-details">{details}</p>}
			{asked === "choice" && !over && <PopulationWindow check={check} onMemory={onMemory} onClosed={() => setAsked(null)} />}
			{asked === "stop" && !over && <StopQuestion check={check} onClosed={() => setAsked(null)} />}
		</>
	);
}

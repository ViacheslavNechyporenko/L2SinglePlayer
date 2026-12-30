// The bot AI model on this computer: its card on "Intelligence" (how to get it, how far its download is, whether the world uses it), the
// tick of the page "Setup" and the quiet line of a download beside the world, also of the game and of the voice. The rules - src\llm.ts, aside.ts.
import { useId } from "react";
import { asideNow, elsewhere, type Aside } from "../aside";
import { useWords, type WordKey } from "../i18n";
import { cardWord, mayUse, meanwhile, placeOf, useWord, worksFrom, type Place } from "../llm";
import { roundGb } from "../memory";
import type { Check, LlmOffer, LlmSwitch, ModelService, ProjectState } from "../project";
import { closedFor, mayInstallLlm, wholeMinutes, wholePercent } from "../setup";
import { WIZARD_FILE } from "./files";
import { Icon } from "./icons";

/** What the video card of this computer means for the model. */
function AboutCard({ offer }: { offer: LlmOffer }) {
	const { t } = useWords();
	const { word, args } = cardWord(offer);
	return (
		<>
			<p className="tone-quiet">{t(word, args)}</p>
			{offer.weak && (
				<p className="line tone-attention">
					<Icon name="attention" size={20} />
					<span>{t("llm.weak")}</span>
				</p>
			)}
		</>
	);
}

interface TickProps {
	offer: LlmOffer;
	takes: boolean;
	closed: boolean;
	onTake: (takes: boolean) => void;
}

/** Whether "Install" brings the model too. */
export function LlmTick({ offer, takes, closed, onTake }: TickProps) {
	const { t } = useWords();
	const id = useId();
	return (
		<div className="llm-tick">
			<label className="check">
				{/* Not `disabled`: it would lose the focus of the keyboard at the very press of "Install". */}
				<input
					type="checkbox"
					checked={takes}
					aria-disabled={closed}
					aria-describedby={`${id}-about`}
					onChange={({ target }) => closed || onTake(target.checked)}
				/>
				<span>{t("llm.name")}</span>
				<span className="tone-quiet">{t("llm.size", { gb: roundGb(offer.bytes) })}</span>
			</label>
			<div id={`${id}-about`} className="llm-about">
				<AboutCard offer={offer} />
				{!takes && <p className="tone-quiet">{t("llm.later")}</p>}
			</div>
		</div>
	);
}

const LOADS: Record<Aside, { here: WordKey; elsewhere: WordKey }> = {
	llm: { here: "llm.loads", elsewhere: "llm.elsewhere" },
	client: { here: "client.loads", elsewhere: "client.elsewhere" },
	voice: { here: "voice.loads", elsewhere: "voice.elsewhere" },
};

/** Home and the footer: the world lives on beside the download. */
export function AsideLoads({ data }: { data: ProjectState | null }) {
	const { t } = useWords();
	const now = asideNow(data?.setup);
	const other = elsewhere(data?.setup);
	const words = now ? t(LOADS[now.stage].here, { percent: wholePercent(now.percent) }) : other && t(LOADS[other].elsewhere);
	return words && <span className="llm-loads tone-quiet">{words}</span>;
}

/** Why the last press did nothing, in the words of the launcher; those of the step are in the details. */
function Failure({ check: { refused, llmFailure, setupFailure } }: { check: Check }) {
	const { t } = useWords();
	const kind = refused?.order.kind;
	const refusedHere = kind === "useLlm" || kind === "installLlm" ? refused : null;
	const failure = llmFailure ?? (setupFailure?.of === "installLlm" ? setupFailure : null);
	// "closed" - the card itself says what stands in the way.
	if (!refusedHere && (!failure || failure.kind === "closed")) {
		return null;
	}
	const word = failure?.kind === "timedOut" ? "memory.timedOut" : failure?.kind === "notStarted" ? "memory.notStarted" : failure?.kind === "busy" ? "setup.refusal.busy" : "llm.use.failed";
	const details = refusedHere ? refusedHere.details : failure?.details;
	return (
		<div className="step-failure" role="status">
			<p className="tone-error">{t(word)}</p>
			{details && (
				<details>
					<summary>{t("diag.errorDetails")}</summary>
					<p className="path">{details}</p>
				</details>
			)}
		</div>
	);
}

function Loads({ data, on, percent, onSetup }: { data: ProjectState; on: boolean; percent: number | null; onSetup: () => void }) {
	const { t } = useWords();
	const can = percent === null ? null : meanwhile(data);
	return (
		<>
			<p className="memory-now">
				<strong>{percent === null ? t("llm.loads.first") : t("llm.loads", { percent: wholePercent(percent) })}</strong>
				{can && <span>{t(can)}</span>}
			</p>
			{percent !== null && <p className="tone-quiet">{t(on ? worksFrom(data) : "llm.stillOff")}</p>}
			<div className="actions">
				<button type="button" className="secondary action" onClick={onSetup}>
					<span>{t("llm.toSetup")}</span>
				</button>
			</div>
		</>
	);
}

interface OfferProps {
	check: Check;
	data: ProjectState;
	setup: NonNullable<ProjectState["setup"]>;
	place: Extract<Place, { kind: "offer" }>;
	on: boolean;
}

function Offer({ check: { busy, perform }, data, setup, place: { offer, left, installed }, on }: OfferProps) {
	const { t } = useWords();
	const id = useId();
	const open = mayInstallLlm(setup, busy);
	const closed = closedFor("llm", setup);
	const begins = busy === "installLlm";
	const note = closed ?? (data.verdict.ready ? "llm.beside" : meanwhile(data));
	return (
		<>
			<p>{t("llm.gives")}</p>
			<AboutCard offer={offer} />
			{left && <p className="tone-attention">{t(left === "stopped" ? "setup.stopped.kept" : left === "broken" ? "llm.interrupted" : installed ? "llm.failedTest" : "llm.failed")}</p>}
			{!installed && (
				<>
					{!on && <p className="tone-quiet">{t("llm.stillOff")}</p>}
					<p className="tone-quiet">
						{t("setup.server.timeNet", { minutes: wholeMinutes(offer.seconds) })} {t("setup.server.diskLlm")}
					</p>
				</>
			)}
			<div className="actions">
				<button
					type="button"
					className="primary action"
					aria-disabled={!open}
					aria-describedby={`${id}-note`}
					onClick={() => open && perform({ kind: "installLlm", client: false, voice: false })}
				>
					{(begins || closed) && <Icon name={begins ? "checking" : "lock"} size={20} />}
					<span>{t(begins ? "setup.begins" : left === "stopped" ? "setup.continueLoad" : left === "broken" ? "setup.continue" : left ? "setup.repeat" : "llm.install")}</span>
				</button>
				<p id={`${id}-note`} className="action-note">
					{!installed && <span>{t("llm.size", { gb: roundGb(offer.bytes) })}</span>}
					{note && <span>{t(note)}</span>}
				</p>
			</div>
		</>
	);
}

function Use({ check: { busy, perform }, llm, model }: { check: Check; llm: LlmSwitch; model: ModelService }) {
	const { t } = useWords();
	const id = useId();
	const changing = busy === "useLlm";
	const may = mayUse(llm, busy);
	const { locked } = llm;
	const lock = locked && (locked === "llmElsewhere" ? "setup.closed.llmElsewhere" : (`llm.locked.${locked}` as const));
	return (
		<div className="actions">
			{/* Not `disabled`: it would lose the focus of the keyboard while the step runs. */}
			<button
				type="button"
				role="switch"
				className="setting-switch updates-switch"
				aria-checked={llm.on}
				aria-disabled={!may}
				aria-describedby={`${id}-note`}
				onClick={() => may && perform({ kind: "useLlm", on: !llm.on })}
			>
				<span className="setting-knob" aria-hidden="true" />
				<span>{t("llm.use")}</span>
				{(changing || lock) && <Icon name={changing ? "checking" : "lock"} size={20} />}
			</button>
			<p id={`${id}-note`} className="action-note" role="status">
				<span>{t(useWord(llm, model))}</span>
				<span>{t(lock ?? "llm.use.when")}</span>
			</p>
		</div>
	);
}

interface CardProps {
	check: Check;
	data: ProjectState;
	llm: LlmSwitch;
	/** The page "Setup" with the course of the work. */
	onSetup: () => void;
}

export function LlmCard({ check, data, llm, onSetup }: CardProps) {
	const { t } = useWords();
	const place = placeOf(data.setup, llm);
	return (
		<section className="panel card">
			<h2>
				<Icon name="mind" size={28} />
				<span>{t("llm.title")}</span>
			</h2>
			{place.kind === "loads" && <Loads data={data} on={llm.on} percent={place.percent} onSetup={onSetup} />}
			{place.kind === "elsewhere" && <p>{t("setup.closed.llmElsewhere")}</p>}
			{place.kind === "offer" && data.setup && <Offer check={check} data={data} setup={data.setup} place={place} on={llm.on} />}
			{(place.kind === "installed" || (place.kind === "offer" && place.installed)) && <Use check={check} llm={llm} model={data.running.chatModel} />}
			{place.kind === "absent" && <p className="tone-attention">{t("llm.absent", { file: WIZARD_FILE })}</p>}
			<Failure check={check} />
		</section>
	);
}

// The course of a work on the server and how it ended: one for the page "Setup" and for "Repair" of the page "Diagnostics".
import { useId } from "react";
import { asideNow } from "../aside";
import { buttonOf } from "../button";
import { useWords, type WordKey } from "../i18n";
import { meanwhile, worksFrom } from "../llm";
import type { Check, Job, JobEnd, JobKind, ProjectState, Setup as SetupState, StageId, StageView, StepFailure } from "../project";
import { phaseWord, stageWord } from "../repair";
import { clock, endOf, jobTitle, loadedOf, mayRepeat, needsNewLauncher, repeatClosed, repeatOf, repeatWord, wholePercent, type Channel, type News } from "../setup";
import type { Line } from "../sleep";
import { WIZARD_FILE } from "./files";
import { Icon, type IconName } from "./icons";
import { StopFailure, StopLoading } from "./StopLoading";

const STAGE_LOOKS: Record<StageView["state"], { icon: IconName; tone: string }> = {
	waiting: { icon: "quiet", tone: "quiet" },
	running: { icon: "checking", tone: "attention" },
	done: { icon: "ok", tone: "ok" },
	skipped: { icon: "ok", tone: "quiet" },
	failed: { icon: "missing", tone: "error" },
};

function Stages({ kind, stages }: { kind: JobKind; stages: StageView[] }) {
	const { t } = useWords();
	return (
		<ol className="setup-stages">
			{stages.map(({ id, state, seconds }) => {
				const { icon, tone } = STAGE_LOOKS[state];
				return (
					<li key={id} className={`setup-stage setup-stage-${state}`} aria-current={state === "running" ? "step" : undefined}>
						<span className={`tone-${tone}`}>
							<Icon name={icon} size={20} />
						</span>
						<span>{t(stageWord(kind, id))}</span>
						<span className={`tone-${tone}`}>{t(`setup.state.${state}`)}</span>
						<span className="setup-time">{seconds === null || state === "skipped" ? "" : clock(seconds)}</span>
					</li>
				);
			})}
		</ol>
	);
}

function LogButton({ check: { busy, perform } }: { check: Check }) {
	const { t } = useWords();
	return (
		<button type="button" className="secondary action" aria-disabled={busy !== null} onClick={() => busy === null && perform({ kind: "setupLog" })}>
			<Icon name="report" size={20} />
			<span>{t("setup.log")}</span>
		</button>
	);
}

/** Wakes the world as Home does. */
function WakeButton({ check, state, look, onWake }: { check: Check; state: ProjectState; look: "primary" | "secondary"; onWake: () => void }) {
	const { t } = useWords();
	const { word, action } = buttonOf(state.verdict, check.busy);
	return (
		action === "wake" && (
			<button type="button" className={`${look} action`} onClick={onWake}>
				<span>{t(word)}</span>
			</button>
		)
	);
}

export function CourseCard({ check, state, job, onWake }: { check: Check; state: ProjectState; job: Job; onWake: () => void }) {
	const { t } = useWords();
	const id = useId();
	const { kind, background, percent, asidePercent, stages, now, seconds } = job;
	// Of what the title names: beside the world that is the model, the game or the voice alone, as Home and the footer say it.
	const whole = wholePercent(asidePercent ?? percent);
	const model = asideNow({ job })?.stage === "llm";
	const loaded = loadedOf(now);
	const can = background ? meanwhile(state) : null;
	return (
		<section className="panel card">
			<div className="setup-course">
				<strong className="setup-percent">{whole}%</strong>
				<h2 id={`${id}-title`}>{t(jobTitle(job))}</h2>
				<span className="setup-passed">{t("setup.passed", { time: clock(seconds) })}</span>
			</div>
			<div className="setup-track" role="progressbar" aria-labelledby={`${id}-title`} aria-valuemin={0} aria-valuemax={100} aria-valuenow={whole}>
				<div className="setup-fill" style={{ width: `${whole}%` }} />
			</div>
			<p className="setup-now">
				{/* The megabytes change every second: only the phase is read aloud. */}
				<span role="status">{t("setup.now", { what: t(phaseWord(kind, now.phase)) })}</span>
				{loaded && <span className="tone-quiet">{t(loaded.word, loaded.args)}</span>}
			</p>
			{now.slow && (
				<p className="line tone-attention">
					<Icon name="attention" size={20} />
					<span>{t("setup.slow")}</span>
				</p>
			)}
			{can && <p>{t(can)}</p>}
			{model && state.llm?.on !== false && <p className="tone-quiet">{t(worksFrom(state))}</p>}
			<Stages kind={kind} stages={stages} />
			<StopFailure check={check} />
			<div className="actions setup-end-actions">
				{background && <WakeButton check={check} state={state} look="primary" onWake={onWake} />}
				<StopLoading check={check} />
				<LogButton check={check} />
				<p className="action-note setup-small">{t("setup.about")}</p>
			</div>
		</section>
	);
}

interface EndProps {
	check: Check;
	state: ProjectState;
	setup: SetupState;
	last: JobEnd;
	picked: Channel | null;
	/** Without them nothing is said of the versions: a repair has nothing to do with them. */
	news?: News;
	/** Why "Repeat" waits for the player: something chosen on the page is wrong. */
	wrong?: WordKey | null;
	/** Its button is the main one of the page. */
	main: boolean;
	/** The date and the size of the world that is set aside. */
	copy?: string | null;
	onRepeat: () => void;
	onWake: () => void;
	/** The card of the bot AI model on "Intelligence"; no repair speaks of it. */
	onLocalAi?: () => void;
}

/** The end of the work without the model, or with one that is switched off or may not work: where its card is. */
const LOCAL_AI_WORDS: WordKey[] = ["setup.left.llm", "setup.left.llmOff", "setup.failed.llmHere"];

export function LocalAiButton({ onPress }: { onPress: () => void }) {
	const { t } = useWords();
	return (
		<button type="button" className="secondary action" onClick={onPress}>
			<span>{t("llm.toLocal")}</span>
		</button>
	);
}

const END_ICONS: Record<"ok" | "quiet" | "attention" | "error", IconName> = { ok: "ok", quiet: "quiet", attention: "attention", error: "missing" };

export function EndCard({ check, state, setup, last, picked, news, wrong = null, main, copy = null, onRepeat, onWake, onLocalAi }: EndProps) {
	const { t } = useWords();
	const { title, tone, lines, stage, details, retry, also } = endOf(last, state, copy);
	const work = repeatOf(last, setup);
	const repeats = wrong === null && mayRepeat(work, setup, check.busy, picked, news);
	const closed = repeatClosed(last, setup, picked, news) ?? wrong;
	const said = (all: Line[], at: StageId | null) =>
		all.map((line) => (
			<p key={line.word} className={`tone-${line.tone}`}>
				{t(line.word, { ...args, stage: at && t(stageWord(last.kind, at)), ...line.args })}
			</p>
		));
	const args = { file: WIZARD_FILE, version: state.projectVersion ?? t("diag.unknown") };
	return (
		<section className="panel card">
			<div className="setup-course">
				<span className={`tone-${tone}`}>
					<Icon name={END_ICONS[tone]} size={28} />
				</span>
				<h2 role="status">{t(title)}</h2>
				<span className="setup-passed">{t("setup.passed", { time: clock(last.seconds) })}</span>
			</div>
			<div className="setup-lines">
				{said(lines, stage)}
				{details && <p className="path setup-details">{details}</p>}
			</div>
			{also?.map((one) => (
				<div key={one.stage} className="setup-lines">
					{said(one.lines, one.stage)}
					{one.details && <p className="path setup-details">{one.details}</p>}
				</div>
			))}
			<Stages kind={last.kind} stages={last.stages} />
			<div className="actions setup-end-actions">
				{retry && (
					<button type="button" className={`${main ? "primary" : "secondary"} action`} aria-disabled={!repeats} onClick={() => repeats && onRepeat()}>
						{closed && <Icon name="lock" size={20} />}
						<span>{t(repeatWord(last, setup))}</span>
					</button>
				)}
				<WakeButton check={check} state={state} look={retry || setup.unfinished || needsNewLauncher(setup) ? "secondary" : "primary"} onWake={onWake} />
				{onLocalAi && lines.some(({ word }) => LOCAL_AI_WORDS.includes(word)) && <LocalAiButton onPress={onLocalAi} />}
				<LogButton check={check} />
				{retry && closed && <p className="action-note">{t(closed)}</p>}
			</div>
		</section>
	);
}

/** Why the last press began nothing. How a work that was begun ended is said by its card. */
export function NotBegun({ failure: { kind, details } }: { failure: StepFailure }) {
	const { t } = useWords();
	return (
		<>
			<p className="tone-attention">{t(kind === "closed" || kind === "busy" ? `setup.refusal.${kind}` : "setup.refusal.failed")}</p>
			{details && <p className="path setup-details">{details}</p>}
		</>
	);
}

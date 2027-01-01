// The tab "Rates" (ADR-2002): the numbers of server\game\config\Rates.ini. All that is typed is saved together, by one step of the
// setup (33), whether the world lives or not: the server reads them only at its start.
import { useEffect, useId, useRef, useState, type FormEvent, type KeyboardEvent } from "react";
import { changesRates } from "../../button";
import { useWords, type Translate } from "../../i18n";
import type { Busy, Check, ProjectState, ServerRates } from "../../project";
import {
	isBlank,
	MAIN_KEYS,
	MORE_KEYS,
	NO_DRAFT,
	PARITY_KEYS,
	PRESET_NAMES,
	presetDraft,
	presetOf,
	roundRate,
	settled,
	switchParity,
	typeRate,
	untyped,
	viewRates,
	type RateField,
	type RateKey,
	type RatesDraft,
} from "../../rates";
import { Unready } from "../Unready";
import { Title } from "./Hint";

/** Not a multiplier: a number of items. */
const COUNT: RateKey = "DropMaxOccurrencesNormal";
/** Characters of a value the core sends (server_rates.rs SHOWN). */
const LENGTH = 32;

/** Where the file has it. */
const inFile = (key: RateKey) => (key === "ADENA" ? "DropAmountMultiplierByItemId: 57" : key);

function noteOf(t: Translate, key: RateKey, { closed, problem, rounded, broken, was }: RateField): { text: string; tone: string } | null {
	if (problem) {
		return { text: t(`rates.problem.${problem}`), tone: "tone-attention" };
	}
	if (closed === "absent") {
		return { text: t("rates.closed.absent"), tone: "tone-quiet" };
	}
	if (closed === "base") {
		return { text: t("rates.closed.base", { name: t(key === "RatePartySp" ? "rates.name.RateSp" : "rates.name.RateXp") }), tone: "tone-quiet" };
	}
	const parts = [
		was !== null && t(key === COUNT ? "rates.wasCount" : "rates.was", { value: was }),
		rounded !== null && t(key === COUNT ? "rates.roundedCount" : "rates.rounded", { value: rounded }),
		broken && t("rates.broken"),
	].filter(Boolean);
	return parts.length === 0 ? null : { text: parts.join("; "), tone: rounded !== null || broken ? "tone-attention" : "tone-quiet" };
}

interface RowProps {
	rate: RateKey;
	field: RateField;
	/** Nothing can be typed now. */
	locked: boolean;
	onType: (text: string) => void;
	onBack: () => void;
	/** The field is left with a number that is not the one to be written. */
	onRound: () => void;
}

function RateRow({ rate, field, locked, onType, onBack, onRound }: RowProps) {
	const { t } = useWords();
	const id = useId();
	const note = noteOf(t, rate, field);
	const name = t(`rates.name.${rate}`);
	const closed = locked || field.closed !== null;
	const onKey = (event: KeyboardEvent<HTMLInputElement>) => {
		if (event.key === "Escape" && !closed) {
			event.preventDefault();
			onBack();
		}
	};
	return (
		<li className="setting">
			<div className="setting-head">
				<Title title={name}>
					<p>{t(`rates.hint.${rate}`)}</p>
				</Title>
				<p className="setting-key">{inFile(rate)}</p>
			</div>
			<div className="setting-control">
				<span className="rate-times" aria-hidden="true">
					{rate === COUNT ? "" : "×"}
				</span>
				{/* Not `disabled`: it would lose the focus of the keyboard while the step runs. */}
				<input
					className={`setting-input setting-number ${closed ? "rate-closed" : ""}`}
					type="text"
					inputMode="decimal"
					spellCheck={false}
					autoComplete="off"
					value={field.text}
					maxLength={LENGTH}
					readOnly={closed}
					aria-label={name}
					aria-invalid={field.problem !== null}
					aria-describedby={`${id}-note`}
					onChange={(event) => onType(event.currentTarget.value)}
					onKeyDown={onKey}
					onBlur={() => !closed && field.rounded !== null && onRound()}
				/>
			</div>
			<div id={`${id}-note`} className={`setting-note ${note?.tone ?? ""}`} role="status">
				{note?.text ?? ""}
			</div>
		</li>
	);
}

/** Why nothing changed, in the words of the launcher; the words of the step are in the details. */
function Failure({ check: { refused, ratesFailure }, locked }: { check: Check; locked: boolean }) {
	const { t } = useWords();
	const refusedHere = refused && changesRates(refused.order.kind) ? refused : null;
	// "closed" - the line above says what stands in the way.
	if (!refusedHere && (!ratesFailure || (ratesFailure.kind === "closed" && locked))) {
		return null;
	}
	const kind = refusedHere ? null : ratesFailure?.kind;
	const details = refusedHere ? refusedHere.details : ratesFailure?.details;
	return (
		<div className="step-failure">
			<p className="tone-error">{t(kind === "timedOut" || kind === "notStarted" ? `memory.${kind}` : "rates.failed")}</p>
			{details && (
				<details>
					<summary>{t("diag.errorDetails")}</summary>
					<p className="path">{details}</p>
				</details>
			)}
		</div>
	);
}

/** The server has read the file already, or reads it now. */
function worldWorks({ running, verdict }: ProjectState): boolean {
	return running.gameServer.activity === "running" || running.gameServer.activity === "starting" || verdict.world === "starting";
}

interface FormProps {
	check: Check;
	data: ProjectState;
	rates: ServerRates;
	draft: RatesDraft;
	onDraft: (change: (last: RatesDraft) => RatesDraft) => void;
	/** What the last press came to. */
	said: "rates.saved" | "rates.undone" | null;
}

function Form({ check, data, rates, draft, onDraft, said }: FormProps) {
	const { t } = useWords();
	const id = useId();
	const { busy, perform } = check;
	const { values, canUndo, locked: lock } = rates;
	const { fields, parity, changes, wrong } = viewRates(values, draft);
	const doing = changesRates(busy) ? busy : null;
	const locked = lock !== null || doing !== null;
	const preset = lock === "noFile" ? null : presetOf(values, draft);
	const blank = isBlank(draft);
	const maySave = !locked && busy === null && wrong.length === 0 && Object.keys(changes).length > 0;
	const mayUndo = !locked && busy === null && canUndo;
	const moreChanged = MORE_KEYS.filter((key) => fields[key].was !== null || fields[key].problem !== null).length;

	const save = (event: FormEvent) => {
		event.preventDefault();
		if (maySave) {
			perform({ kind: "setRates", values: changes });
		}
	};
	const row = (key: RateKey) => (
		<RateRow
			key={key}
			rate={key}
			field={fields[key]}
			locked={locked}
			onType={(text) => onDraft((last) => typeRate(values, last, key, text))}
			onBack={() => onDraft((last) => untyped(last, key))}
			onRound={() => onDraft((last) => roundRate(values, last, key))}
		/>
	);
	const line = (): { text: string; tone: string } => {
		if (doing) {
			return { text: t(doing === "setRates" ? "author.saving" : "rates.undoing"), tone: "tone-quiet" };
		}
		if (wrong[0]) {
			return { text: t("rates.wrong", { name: t(`rates.name.${wrong[0]}`) }), tone: "tone-attention" };
		}
		if (Object.keys(changes).length > 0) {
			return { text: t("rates.unsaved"), tone: "tone-attention" };
		}
		return said ? { text: t(said), tone: "tone-ok" } : { text: t("rates.same"), tone: "tone-quiet" };
	};
	const state = line();
	return (
		<form className="rates" onSubmit={save}>
			<p className="author-note">{t("rates.about")}</p>
			<p className={lock ? "tone-attention" : "tone-quiet"} role="status">
				{t(lock ? `rates.locked.${lock}` : worldWorks(data) ? "rates.when.works" : "rates.when.later")}
			</p>
			{lock !== "noFile" && (
				<>
					<div className="author-actions" role="group" aria-labelledby={`${id}-presets`}>
						<span id={`${id}-presets`}>{t("rates.presets")}</span>
						{PRESET_NAMES.map((name) => (
							<button
								key={name}
								type="button"
								className="secondary author-button rates-preset"
								aria-pressed={name === preset}
								aria-disabled={locked}
								onClick={() => locked || onDraft(() => presetDraft(values, name))}
							>
								{t(`rates.preset.${name}`)}
							</button>
						))}
						<span className="tone-quiet rates-presets-note">{t("rates.presets.note")}</span>
					</div>
					<ul className="settings-grid">
						{MAIN_KEYS.map(row)}
						<li className="setting">
							<div className="setting-head">
								<Title title={t("rates.parity")}>
									<p>{t("rates.parity.hint")}</p>
								</Title>
							</div>
							<div className="setting-control">
								<button
									type="button"
									role="switch"
									className="setting-switch"
									aria-checked={parity === true}
									aria-disabled={locked || parity === null}
									aria-label={t("rates.parity")}
									onClick={() => locked || parity === null || onDraft((last) => switchParity(values, last, !parity))}
								>
									<span className="setting-knob" aria-hidden="true" />
									<span>{t(parity ? "author.on" : "author.offValue")}</span>
								</button>
							</div>
							<div className="setting-note tone-quiet" role="status">
								{parity === false ? t("rates.parity.off") : ""}
							</div>
						</li>
						{PARITY_KEYS.map(row)}
					</ul>
					<details className="rates-more">
						<summary>
							{t("rates.more")}
							{moreChanged > 0 && <span className="tone-attention"> · {t("rates.more.changed", { count: moreChanged })}</span>}
						</summary>
						<ul className="settings-grid">{MORE_KEYS.map(row)}</ul>
					</details>
					<div className="rates-bar">
						<Failure check={check} locked={lock !== null} />
						<div className="author-actions">
							<button type="submit" className="primary author-button" aria-disabled={!maySave} aria-describedby={`${id}-state`}>
								{t("author.save")}
							</button>
							<button
								type="button"
								className="secondary author-button"
								aria-disabled={blank || locked}
								onClick={() => blank || locked || onDraft(() => NO_DRAFT)}
							>
								{t("rates.reset")}
							</button>
							<button
								type="button"
								className="secondary author-button"
								aria-disabled={!mayUndo}
								title={t("rates.undo.about")}
								onClick={() => mayUndo && perform({ kind: "undoRates" })}
							>
								{t("memory.undo")}
							</button>
							<p id={`${id}-state`} className={state.tone} role="status">
								{state.text}
							</p>
						</div>
					</div>
				</>
			)}
		</form>
	);
}

export function Rates({ check }: { check: Check }) {
	const { data, busy, refused, ratesFailure } = check;
	const rates = data?.serverRates ?? null;
	// Here and not in the form: what is typed outlives a check that failed.
	const [draft, setDraft] = useState(NO_DRAFT);
	const [said, setSaid] = useState<FormProps["said"]>(null);
	const pressed = useRef<Busy | null>(null);
	const doing = changesRates(busy) ? busy : null;
	const failed = ratesFailure !== null || (refused !== null && changesRates(refused.order.kind));

	const values = rates?.values;
	const written = JSON.stringify(values);
	useEffect(() => {
		if (values) {
			setDraft((last) => settled(values, last));
		}
		// The same numbers come with every check in a new object.
	}, [written]);

	useEffect(() => {
		if (doing) {
			setSaid(null);
		} else if (pressed.current && !failed) {
			setSaid(pressed.current === "setRates" ? "rates.saved" : "rates.undone");
		}
		pressed.current = doing;
	}, [doing]);

	if (!data || !rates) {
		return <Unready check={check} />;
	}
	const change = (next: (last: RatesDraft) => RatesDraft) => {
		setSaid(null);
		setDraft(next);
	};
	return <Form check={check} data={data} rates={rates} draft={draft} onDraft={change} said={said} />;
}

// The keys of life.ini on the page (ADR-0100, ADR-2001), for the screens "Settings" and "Intelligence": SettingsState - the line of the
// state of the server; SettingRows - one line per key: its name with the "?" and the key itself under it, the control, what the last
// write came to - in columns of one width on every line. A switch and a list go to the server at once, a number and a text with "Save"
// or Enter. On a world that does not live the values are only read.
import type { KeyboardEvent } from "react";
import { keyLine, mixShares, settingTitle, settingWords, shareText } from "../../authorPages";
import { isWordKey, useWords, type Translate } from "../../i18n";
import { clockOf, numberHint, type AuthorScreen, type Bounds, type Row, type RowNote } from "../../authorSettings";
import { Title } from "./Hint";

/** The server may send a choice the launcher does not know. */
function choiceWord(t: Translate, choice: string): string {
	const key = `author.choice.${choice}`;
	return isWordKey(key) ? t(key) : choice;
}

/** A value to read: on a world that does not live, and in the hint of the list. */
function shownValue(t: Translate, row: Row): string {
	if (row.value === null) {
		return t("author.notInFile");
	}
	if (row.value.trim() === "") {
		return t("author.empty");
	}
	if (row.kind === "bool" && row.switch !== null) {
		return t(row.switch ? "author.on" : "author.offValue");
	}
	if (row.kind === "choice") {
		return choiceWord(t, row.value.trim());
	}
	return row.unit ? `${row.value.trim()} ${t(`unit.${row.unit}`)}` : row.value.trim();
}

function rangeOf(t: Translate, { min, max, zero }: Bounds): string {
	if (max === null) {
		return t("author.rangeFrom", { min });
	}
	return t(zero ? "author.rangeZero" : "author.range", { min, max });
}

function About({ row }: { row: Row }) {
	const { lang, t } = useWords();
	const words = settingWords(lang, row.key);
	const bounds = row.bounds;
	return (
		<>
			<p>{words?.hint ?? row.note ?? t("author.noNote")}</p>
			{!words && <p className="tone-quiet">{t("author.strange")}</p>}
			{bounds && (
				<p className="tone-quiet">
					{rangeOf(t, bounds)}
					{bounds.integer && ` ${t("author.whole")}`}
				</p>
			)}
			{words && row.note && (
				<p className="tone-quiet">
					{t("setting-key.comment")}: <span lang="en">{row.note}</span>
				</p>
			)}
		</>
	);
}

/**
 * Under the control: what is going on, what the last write came to, or what the server will make of the typed number. The hint of
 * a draft only while the line can be changed: a world that fell asleep, an old list or a server of another folder show no field.
 */
function noteOf(t: Translate, row: Row, screen: AuthorScreen, editable: boolean): { text: string; tone: string } | null {
	if (screen.busy === row.key) {
		return { text: t("author.saving"), tone: "tone-quiet" };
	}
	const draft = screen.drafts[row.key];
	if (editable && draft !== undefined && row.kind === "number") {
		const hint = numberHint(draft, row.bounds);
		if (!hint.ok) {
			return { text: t("author.notNumber"), tone: "tone-attention" };
		}
		if (hint.uses !== null) {
			return { text: t("author.willUse", { value: hint.uses }), tone: "tone-attention" };
		}
	}
	const note: RowNote | undefined = screen.notes[row.key];
	if (!note) {
		return null;
	}
	if (note.kind === "rejected") {
		// The core sends the code of its reason; anything else (the command broke) is shown as it is.
		const reason = `author.reason.${note.details}`;
		return { text: isWordKey(reason) ? t(reason) : t("author.rejected", { details: note.details }), tone: "tone-error" };
	}
	const { outcome } = note;
	switch (outcome.kind) {
		case "saved":
			return {
				text: note.written === null ? t("author.outcome.saved") : t("author.written", { value: note.written }),
				tone: note.written === null ? "tone-ok" : "tone-attention",
			};
		case "refused":
			return outcome.text.trim() === ""
				? { text: t("author.outcome.refusedSilent"), tone: "tone-error" }
				: { text: t(`author.outcome.${outcome.kind}`, { text: outcome.text }), tone: "tone-error" };
		default:
			return { text: t(`author.outcome.${outcome.kind}`), tone: "tone-attention" };
	}
}

interface RowProps {
	row: Row;
	screen: AuthorScreen;
	editable: boolean;
	/** Of a share of the classes: what part of the new bots it makes. */
	share: string | null;
}

function Control({ row, screen, editable, share }: RowProps) {
	const { lang, t } = useWords();
	const busy = screen.busy !== null;
	if (!editable) {
		const value = shownValue(t, row);
		return (
			<>
				<span className={row.value === null ? "setting-value tone-quiet" : "setting-value"} title={value}>
					{value}
				</span>
				{share && <span className="setting-share">{share}</span>}
			</>
		);
	}
	if (row.kind === "bool") {
		if (row.switch === null) {
			// A value of its own: no side of a switch is true, the player picks one.
			return (
				<span className="setting-line">
					<span className="setting-value tone-attention" title={t("author.own", { value: row.value ?? "" })}>
						{t("author.own", { value: row.value ?? "" })}
					</span>
					<button type="button" className="secondary setting-button" aria-disabled={busy} onClick={() => busy || screen.write(row.key, "true")}>
						{t("author.turnOn")}
					</button>
					<button type="button" className="secondary setting-button" aria-disabled={busy} onClick={() => busy || screen.write(row.key, "false")}>
						{t("author.turnOff")}
					</button>
				</span>
			);
		}
		const on = row.switch;
		return (
			<button
				type="button"
				role="switch"
				className="setting-switch"
				aria-checked={on}
				aria-disabled={busy}
				aria-label={settingTitle(lang, row.key)}
				onClick={() => busy || screen.write(row.key, on ? "false" : "true")}
			>
				<span className="setting-knob" aria-hidden="true" />
				<span>{t(on ? "author.on" : "author.offValue")}</span>
			</button>
		);
	}
	if (row.kind === "choice") {
		const current = (row.value ?? "").trim();
		const own = !row.choices.includes(current);
		return (
			<select
				className="setting-select"
				value={current}
				disabled={busy}
				aria-label={settingTitle(lang, row.key)}
				onChange={(event) => screen.write(row.key, event.currentTarget.value)}
			>
				{own && (
					<option value={current} disabled>
						{current === "" ? t("author.empty") : t("author.own", { value: current })}
					</option>
				)}
				{row.choices.map((choice) => (
					<option key={choice} value={choice}>
						{choiceWord(t, choice)}
					</option>
				))}
			</select>
		);
	}
	return <Field row={row} screen={screen} share={share} />;
}

/** AiConsole.VALUE_MAX: the server takes one line of up to so many characters (UTF-16, as maxLength counts them). */
const VALUE_MAX = 200;

/** A number or a text: the typed text is a draft until "Save"; a refused one stays. */
function Field({ row, screen, share }: Omit<RowProps, "editable">) {
	const { lang, t } = useWords();
	const draft = screen.drafts[row.key];
	const value = row.value ?? "";
	const text = draft ?? value;
	const fits = row.kind !== "number" || numberHint(text, row.bounds).ok;
	const mayWrite = draft !== undefined && fits && screen.busy === null;
	const save = () => {
		if (mayWrite) {
			screen.write(row.key, text);
		}
	};
	const onKey = (event: KeyboardEvent<HTMLInputElement>) => {
		if (event.key === "Enter") {
			event.preventDefault();
			save();
		} else if (event.key === "Escape" && draft !== undefined) {
			event.preventDefault();
			screen.setDraft(row.key, null);
		}
	};
	return (
		<span className="setting-line">
			<input
				className={row.kind === "number" ? "setting-input setting-number" : "setting-input"}
				type="text"
				inputMode={row.kind === "number" ? "decimal" : "text"}
				spellCheck={false}
				value={text}
				maxLength={VALUE_MAX}
				aria-label={settingTitle(lang, row.key)}
				aria-invalid={!fits}
				onChange={(event) => {
					const typed = event.currentTarget.value;
					screen.setDraft(row.key, typed === value ? null : typed);
				}}
				onKeyDown={onKey}
			/>
			{/* Kept without a unit too: "Save" stands at one place on every line of the tab. */}
			{row.kind === "number" && <span className="setting-unit">{share ?? (row.unit ? t(`unit.${row.unit}`) : "")}</span>}
			<button type="button" className="secondary setting-button setting-save" aria-disabled={!mayWrite} onClick={save}>
				{t("author.save")}
			</button>
		</span>
	);
}

function Setting({ row, screen, editable, share }: RowProps) {
	const { lang, t } = useWords();
	const note = noteOf(t, row, screen, editable);
	const key = keyLine(lang, row);
	return (
		<li className="setting">
			<div className="setting-head">
				<Title title={settingTitle(lang, row.key)}>
					<About row={row} />
				</Title>
				{key && <p className="setting-key">{key}</p>}
			</div>
			<div className="setting-control">
				<Control row={row} screen={screen} editable={editable} share={share} />
			</div>
			{/* It keeps its place while it is empty: a result moves nothing. */}
			<div className={`setting-note ${note?.tone ?? ""}`} role="status">
				{note?.text ?? ""}
			</div>
		</li>
	);
}

const PORTED = ["foreign", "occupied", "silent"];

/** What the server said last: the world lives, sleeps, is another one; "reading" before the first answer. */
export function SettingsState({ screen }: { screen: AuthorScreen }) {
	const { t } = useWords();
	const { view, failure } = screen;
	const settings = view?.settings;
	if (!settings) {
		return (
			<div className="setting-state" role="status">
				<p className={failure ? "tone-error" : "tone-quiet"}>{failure ? t("author.error", { details: failure }) : t("author.loading")}</p>
			</div>
		);
	}
	const tone = settings.state === "live" ? "tone-ok" : settings.editable ? "tone-quiet" : "tone-attention";
	return (
		<div className="setting-state" role="status">
			<p className={view.stale ? "tone-attention" : tone}>
				{t(`author.state.${settings.state}`, PORTED.includes(settings.state) ? { port: settings.port ?? "" } : {})}
				{view.stale && ` ${t("author.stale", { time: clockOf(view.at) })}`}
			</p>
			{settings.failure && <p className="tone-quiet">{t("author.details", { details: settings.failure })}</p>}
			{failure && <p className="tone-error">{t("author.error", { details: failure })}</p>}
		</div>
	);
}

/** `rows` of the last answer (screen.view.settings.rows), in the order of the server. */
export function SettingRows({ screen, rows }: { screen: AuthorScreen; rows: Row[] }) {
	const { lang } = useWords();
	const editable = screen.view?.settings.editable === true && !screen.view.stale;
	const shares = mixShares(rows);
	return (
		<ul className="settings-grid">
			{rows.map((row) => (
				<Setting key={row.key} row={row} screen={screen} editable={editable} share={shareText(lang, shares, row.key)} />
			))}
		</ul>
	);
}

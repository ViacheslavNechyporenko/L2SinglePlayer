// The settings of the cloud (Cloud* of life.ini) as one form: what is typed stays a draft until "Save", which sends only what differs
// from the server. The tab "Cloud" has the cloud itself, the tab "Mentor and agent" their own keys.
import { useEffect, useId, useRef, useState, type ReactNode } from "react";
import { isWordKey, useWords, type Translate } from "../../i18n";
import { changedValues, cloudValue, draftsLeft, fieldsOf, type CloudField, type Drafts } from "../../mind";
import { isOn, type CloudPart } from "../../worldState";
import { Note, succeeded, type Acts } from "./acts";
import { Card, Press } from "./pieces";

export interface CloudDrafts {
	drafts: Drafts;
	setDrafts: (change: (drafts: Drafts) => Drafts) => void;
}

/** AiConsole.VALUE_MAX and the core: one line of up to so many characters. */
const VALUE_MAX = 200;

function hintOf(t: Translate, field: CloudField, cloud: CloudPart): string {
	const price = field.price && cloud[field.price];
	if (price) {
		return t(price.known ? "mind.price.now" : "mind.price.unknown", { in: String(price.in ?? 0), out: String(price.out ?? 0) });
	}
	const key = `mind.field.${field.key}.hint`;
	return field.hint && isWordKey(key) ? t(key) : "";
}

interface FieldProps {
	field: CloudField;
	/** As the server has it. */
	value: string;
	draft: string | undefined;
	hint: string;
	models: string;
	onDraft: (text: string) => void;
}

function Field({ field, value, draft, hint, models, onDraft }: FieldProps) {
	const { t } = useWords();
	const id = useId();
	const text = draft ?? value;
	const word = `mind.field.${field.key}`;
	const about = hint ? `${id}-hint` : undefined;
	const changed = text.trim() !== value.trim() ? "mind-changed" : "";
	let control: ReactNode;
	if (field.kind === "choice") {
		const choices = field.choices ?? [];
		control = (
			<select id={id} className={`setting-select ${changed}`} aria-describedby={about} value={text} onChange={(event) => onDraft(event.currentTarget.value)}>
				{!choices.includes(text) && <option value={text}>{t("mind.form.own", { value: text })}</option>}
				{choices.map((choice) => {
					const name = `mind.kind.${choice}`;
					return (
						<option key={choice} value={choice}>
							{isWordKey(name) ? t(name) : choice}
						</option>
					);
				})}
			</select>
		);
	} else if (field.kind === "switch") {
		const on = isOn(text);
		control = (
			<button
				type="button"
				id={id}
				role="switch"
				className="setting-switch"
				aria-checked={on}
				aria-describedby={about}
				onClick={() => onDraft(String(!on))}
			>
				<span className="setting-knob" aria-hidden="true" />
				<span>{t(on ? "mind.form.on" : "mind.form.off")}</span>
			</button>
		);
	} else {
		control = (
			<input
				id={id}
				className={`setting-input ${changed}`}
				type="text"
				inputMode={field.kind === "number" ? "decimal" : "text"}
				list={field.kind === "model" ? models : undefined}
				autoComplete="off"
				spellCheck={false}
				maxLength={VALUE_MAX}
				aria-describedby={about}
				value={text}
				onChange={(event) => onDraft(event.currentTarget.value)}
			/>
		);
	}
	return (
		<div className="mind-field">
			<label htmlFor={id}>{isWordKey(word) ? t(word) : field.key}</label>
			{control}
			{hint && (
				<p id={`${id}-hint`} className="mind-small tone-quiet">
					{hint}
				</p>
			)}
		</div>
	);
}

interface Props extends CloudDrafts {
	acts: Acts;
	cloud: CloudPart;
	group: CloudField["group"];
	title: string;
	/** What "List of models" brought. */
	models?: string[];
	/** Under the fields. */
	children?: ReactNode;
}

export function CloudForm({ acts, cloud, group, title, drafts, setDrafts, models = [], children }: Props) {
	const { t } = useWords();
	const id = useId();
	const place = group === "cloud" ? "cloudForm" : "mentorForm";
	const fields = fieldsOf(group, drafts.CloudKind ?? cloudValue(cloud, "CloudKind"));
	// A saved draft stays in its field until the next look at the server brings the value: the old one does not flash in between.
	const [sent, setSent] = useState<{ values: Drafts; seen: number | null } | null>(null);
	const seen = useRef(acts.seen);
	seen.current = acts.seen;
	useEffect(() => {
		if (sent && sent.seen !== acts.seen) {
			setDrafts((all) => draftsLeft(all, sent.values));
			setSent(null);
		}
	}, [sent, acts.seen, setDrafts]);
	const changed = changedValues(cloud, fields, sent ? draftsLeft(drafts, sent.values) : drafts);
	const count = Object.keys(changed).length;
	const save = () => {
		void acts.run(place, { kind: "cloudSettings", values: changed }).then((result) => {
			if (succeeded(result)) {
				setSent({ values: changed, seen: seen.current });
			}
		});
	};
	return (
		<Card title={title}>
			<div className="mind-form">
				{fields.map((field) => (
					<Field
						key={field.key}
						field={field}
						value={cloudValue(cloud, field.key) ?? ""}
						draft={drafts[field.key]}
						hint={hintOf(t, field, cloud)}
						models={`${id}-models`}
						onDraft={(text) => setDrafts((all) => ({ ...all, [field.key]: text }))}
					/>
				))}
			</div>
			<datalist id={`${id}-models`}>
				{models.map((model) => (
					<option key={model} value={model} />
				))}
			</datalist>
			{children}
			<div className="mind-row">
				<Press look="primary" closed={acts.closed || count === 0} onPress={save}>
					{t("mind.form.save")}
				</Press>
				<Note
					acts={acts}
					place={place}
					good={() => (count > 0 ? t("mind.form.changed", { count }) : t("mind.saved"))}
				>
					{count > 0 ? t("mind.form.changed", { count }) : t("mind.form.same")}
				</Note>
			</div>
		</Card>
	);
}

// The key of the cloud (ADR-2001, 5). It lives only in the field, which the page does not follow (no value, no state, no draft): the
// press takes it out, clears the field at once and hands it to the core. Never put it into a state, a note or a log.
import { useEffect, useId, useRef, useState } from "react";
import { useWords } from "../../i18n";
import type { CloudPart } from "../../worldState";
import { Note, wordsOf, type Acts } from "./acts";
import { Card, Press } from "./pieces";

/** `shown` - the tab is on view: a key that was typed and not sent does not stay behind. */
export function KeyCard({ acts, cloud, shown }: { acts: Acts; cloud: CloudPart; shown: boolean }) {
	const { t } = useWords();
	const id = useId();
	const field = useRef<HTMLInputElement>(null);
	// Only that nothing was typed, never what was.
	const [empty, setEmpty] = useState(false);
	const [removing, setRemoving] = useState(false);

	const clear = () => {
		if (field.current) {
			field.current.value = "";
		}
	};
	useEffect(() => {
		if (!shown) {
			clear();
			setEmpty(false);
		}
	}, [shown]);

	const save = () => {
		if (acts.closed || !field.current) {
			return;
		}
		const key = field.current.value.trim();
		clear();
		setEmpty(key === "");
		setRemoving(false);
		if (key !== "") {
			void acts.run("key", { kind: "cloudKey", key });
		}
	};
	const remove = () => {
		clear();
		setEmpty(false);
		setRemoving(true);
		void acts.run("key", { kind: "cloudKeyClear" });
	};

	return (
		<Card icon="lock" title={t("mind.key.title")}>
			<p id={`${id}-promise`}>{t("mind.key.promise")}</p>
			<div className="mind-row">
				<label htmlFor={id}>{t("mind.key.field")}</label>
				<input
					ref={field}
					id={id}
					type="password"
					className="setting-input mind-key"
					autoComplete="off"
					spellCheck={false}
					aria-describedby={`${id}-promise`}
					onKeyDown={(event) => {
						if (event.key === "Enter") {
							event.preventDefault();
							save();
						}
					}}
				/>
				<Press look="primary" closed={acts.closed} onPress={save}>
					{t("mind.key.save")}
				</Press>
				<Press look="danger" closed={acts.closed} onPress={remove}>
					{t("mind.key.clear")}
				</Press>
			</div>
			<div className="mind-row">
				<p>
					<strong>{t("mind.key.now", { state: t(cloud.keySet ? "mind.key.set" : "mind.key.notSet") })}</strong>
					{cloud.keyReason && <span className="tone-attention"> {t("mind.key.why", { reason: cloud.keyReason })}</span>}
				</p>
				{empty ? (
					<p className="mind-note tone-attention" role="status">
						{t("mind.key.empty")}
					</p>
				) : (
					<Note
						acts={acts}
						place="key"
						doing={removing ? "mind.key.clearing" : "mind.key.saving"}
						good={({ kind }) => t(kind === "cloudKeyClear" ? "mind.key.cleared" : "mind.key.saved")}
						other={({ result }) =>
							// The core sent nothing: it is not a key. The usual words would not say what to do.
							result.kind === "rejected" && result.reason === "notAnAction" ? { ...wordsOf(t, result, ""), text: t("mind.key.unfit") } : null
						}
					/>
				)}
			</div>
		</Card>
	);
}

// "Settings": who is the administrator of the world. The list is asked for only by a press, and the step decides whether the rights may be
// changed. The rules - src\admins.ts.
import { useId } from "react";
import { adminShown, BOTS_COMMAND, mayAsk, type AdminView, type Row } from "../admins";
import { useWords } from "../i18n";
import type { Check } from "../project";
import { Icon } from "./icons";

function CharacterRow({ row: { name, level, marks, button, note }, may, perform }: { row: Row; may: boolean; perform: Check["perform"] }) {
	const { t } = useWords();
	return (
		<li className="admin-row">
			<span className="admin-name">
				<strong>{name}</strong>
				<span className="tone-quiet">{[t("admin.level", { level }), ...marks.map((mark) => t(mark))].join(", ")}</span>
				{note && <span className="tone-attention">{t(note)}</span>}
			</span>
			{button && (
				// Not `disabled`: it would lose the focus of the keyboard while the step works.
				<button type="button" className="secondary action" aria-disabled={!may} aria-label={`${t(button.word)}: ${name}`} onClick={() => may && perform({ kind: button.kind, name })}>
					{button.goes && <Icon name="checking" size={20} />}
					<span>{t(button.goes ? "admin.goes" : button.word)}</span>
				</button>
			)}
		</li>
	);
}

/** The press was not begun at all, or its command has fallen: these words are of the launcher. */
function pressed({ refused, pressFailure }: Check) {
	const ours = (kind: string | undefined) => kind === "listCharacters" || kind === "giveRights" || kind === "takeRights";
	if (refused && ours(refused.order.kind)) {
		return { kind: "failed", details: refused.details } as const;
	}
	return pressFailure && ours(pressFailure.of) ? pressFailure : null;
}

export function AdminCard({ check, view }: { check: Check; view: AdminView }) {
	const { t } = useWords();
	const id = useId();
	const { busy, perform } = check;
	const { rows, lines, refusal, look, command } = adminShown(view, pressed(check));
	const may = mayAsk(view, busy);
	return (
		<section className="panel card">
			<h2>
				<Icon name="admin" size={28} />
				<span>{t("admin.title")}</span>
			</h2>
			<p>{t("admin.about")}</p>
			<p className="tone-quiet">{t("admin.outside")}</p>
			{rows.length > 0 && (
				<ul className="admin-list" aria-label={t("admin.list")}>
					{rows.map((row) => (
						<CharacterRow key={row.name} row={row} may={may} perform={perform} />
					))}
				</ul>
			)}
			<div id={`${id}-now`} className="setup-lines" role="status">
				{lines.map(({ word, args, tone }) => (
					<p key={word} className={`tone-${tone}`}>
						{t(word, args)}
					</p>
				))}
				{command && <p className="tone-quiet">{t("admin.command", { command: BOTS_COMMAND })}</p>}
				{refusal && <p className="tone-attention">{t(refusal.word)}</p>}
				{refusal?.details && <p className="path setup-details">{refusal.details}</p>}
			</div>
			{look && (
				<div className="actions">
					<button type="button" className="secondary action" aria-disabled={!may} aria-describedby={`${id}-now`} onClick={() => may && perform({ kind: "listCharacters" })}>
						<Icon name={look.goes ? "checking" : "again"} size={20} />
						<span>{t(look.word)}</span>
					</button>
					{look.goes && <p className="action-note">{t("admin.looks")}</p>}
				</div>
			)}
		</section>
	);
}

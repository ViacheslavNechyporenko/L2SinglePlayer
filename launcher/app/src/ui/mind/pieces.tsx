// The small pieces of the tabs of "Intelligence": a button, a bar of a limit, a table, a list of lines, a part the server did not give.
import type { ReactNode } from "react";
import { useWords, type WordKey } from "../../i18n";
import { shareOf } from "../../worldState";
import { Icon, type IconName } from "../icons";

interface ButtonProps {
	children: string;
	closed: boolean;
	onPress: () => void;
	look?: "primary" | "secondary" | "danger";
	/** The full words, where the short ones are not enough: whose button it is. */
	label?: string;
}

/** Closed, it keeps the focus and its place (aria-disabled, not disabled). */
export function Press({ children, closed, onPress, look = "secondary", label }: ButtonProps) {
	return (
		<button
			type="button"
			className={`${look === "danger" ? "secondary mind-danger" : look} mind-button`}
			aria-disabled={closed}
			aria-label={label}
			onClick={() => closed || onPress()}
		>
			{children}
		</button>
	);
}

export function Card({ icon, title, side, children }: { icon?: IconName; title: string; side?: ReactNode; children: ReactNode }) {
	return (
		<section className="panel card">
			<div className="mind-head">
				<h2>
					{icon && <Icon name={icon} size={28} />}
					<span>{title}</span>
				</h2>
				{side}
			</div>
			{children}
		</section>
	);
}

/** The words for a part that did not come: null - it failed on the server; absent - an older server knows nothing of it. */
export function NoPart({ part, word }: { part: unknown; word: WordKey }) {
	const { t } = useWords();
	return (
		<p className="tone-attention" role="alert">
			{t(part === undefined ? "mind.none.old" : word)}
		</p>
	);
}

/** What is spent of a limit; 0 - there is no limit, and the bar stays empty. */
export function Bar({ label, used, limit, show }: { label: string; used: number; limit: number | undefined; show: (value: number) => string }) {
	const { t } = useWords();
	const share = shareOf(used, limit);
	const text = share ? t("mind.usage.of", { used: show(used), limit: show(limit!) }) : t("mind.usage.free", { used: show(used) });
	return (
		<div className="mind-bar">
			<p>
				<span>{label}</span>
				<span className="tone-quiet">{text}</span>
			</p>
			<div
				className="mind-track"
				role="progressbar"
				aria-label={label}
				aria-valuemin={0}
				aria-valuemax={100}
				aria-valuenow={share ? Math.round(share.part * 100) : 0}
				aria-valuetext={text}
			>
				<div className={`mind-fill mind-fill-${share?.level ?? "ok"}`} style={{ width: `${(share?.part ?? 0) * 100}%` }} />
			</div>
		</div>
	);
}

export function Head({ columns }: { columns: WordKey[] }) {
	const { t } = useWords();
	return (
		<thead>
			<tr>
				{columns.map((column) => (
					<th key={column} scope="col">
						{t(column)}
					</th>
				))}
			</tr>
		</thead>
	);
}

/** The lines of a journal as the server wrote them. */
export function Journal({ rows, none }: { rows: string[]; none: WordKey }) {
	const { t } = useWords();
	if (rows.length === 0) {
		return <p className="tone-quiet">{t(none)}</p>;
	}
	return (
		<ul className="mind-journal">
			{rows.map((row, index) => (
				<li key={index}>{row}</li>
			))}
		</ul>
	);
}

// "Stop the download" of what comes beside the world: on Home beside its line, on the page of the work under its course. The rules -
// src\stopping.ts.
import { useId } from "react";
import { useWords } from "../i18n";
import type { Check } from "../project";
import { stopFailure, stopOf } from "../stopping";
import { Icon } from "./icons";
import { AsideLoads } from "./LlmCard";

/** What is said when the press came to nothing: the download goes on. */
export function StopFailure({ check: { data, refused, setupFailure } }: { check: Check }) {
	const { t } = useWords();
	const failure = stopFailure({ refused, setupFailure, job: data?.setup?.job });
	return (
		failure && (
			<div className="setup-lines stop-failure" role="status">
				<p className="tone-attention">{t("stop.failed")}</p>
				{failure.details && <p className="path setup-details">{failure.details}</p>}
			</div>
		)
	);
}

/** In the row of the buttons of the work: it stays in its place, and what is being put in place locks it for a while. */
export function StopLoading({ check: { data, busy, perform } }: { check: Check }) {
	const { t } = useWords();
	const id = useId();
	const stop = stopOf(data?.setup?.job, busy);
	if (!stop) {
		return null;
	}
	const { state } = stop;
	const locked = state === "locked";
	// Not `disabled`: it would lose the focus of the keyboard at the very press.
	return (
		<>
			<button
				type="button"
				className="secondary action"
				aria-disabled={state !== "open"}
				aria-describedby={locked ? `${id}-note` : undefined}
				onClick={() => state === "open" && perform({ kind: "stopLoading", close: false })}
			>
				{(state === "stopping" || locked) && <Icon name={locked ? "lock" : "checking"} size={20} />}
				<span>{t(state === "stopping" ? "stop.goes" : "stop.go")}</span>
			</button>
			{locked && (
				<p id={`${id}-note`} className="action-note">
					{t("stop.locked")}
				</p>
			)}
		</>
	);
}

/** Home: how far the download is, and the quiet way to stop it. The row has its height with and without that way. */
export function HomeLoads({ check }: { check: Check }) {
	const { t } = useWords();
	const { data, busy, perform } = check;
	const state = stopOf(data?.setup?.job, busy)?.state;
	return (
		<>
			<div className="home-loads">
				<AsideLoads data={data} />
				{state && state !== "locked" && (
					<button type="button" className="quiet-link" aria-disabled={state !== "open"} onClick={() => state === "open" && perform({ kind: "stopLoading", close: false })}>
						{t(state === "stopping" ? "stop.goes" : "stop.go")}
					</button>
				)}
			</div>
			<StopFailure check={check} />
		</>
	);
}

import { useWords, type WordKey } from "../i18n";
import { stopOf } from "../localDatabase";
import type { Check } from "../project";
import { serverJob } from "../setup";
import { Icon } from "./icons";

/** The database of the game folder stayed at work without the world: why it is said, the button and what came of it. `word` - what
 * the screen says of it. */
export function StopDatabase({ check, word }: { check: Check; word: WordKey }) {
	const { t } = useWords();
	const { data, busy, databaseFailure, perform } = check;
	const stop = data && stopOf(data.running.database.local, busy, databaseFailure?.kind ?? null);
	// The steps of the setup work with the database themselves.
	if (!stop || serverJob(data?.setup)) {
		return null;
	}
	const { stuck, button, failure } = stop;
	const details = databaseFailure?.details;
	return (
		<div className="stop-database">
			{stuck && <p>{t(word)}</p>}
			{button && (
				// Not `disabled`: it would lose the focus of the keyboard while the step runs.
				<button
					type="button"
					className="secondary action"
					aria-disabled={button !== "open"}
					onClick={() => button === "open" && perform({ kind: "stopDatabase" })}
				>
					{button !== "open" && <Icon name={button === "stopping" ? "checking" : "lock"} size={20} />}
					<span>{t(button === "stopping" ? "database.stopping" : "database.stop")}</span>
				</button>
			)}
			{failure && (
				<div className="step-failure" role="status">
					<p className="tone-error">{t(failure)}</p>
					{details && (
						<details>
							<summary>{t("diag.errorDetails")}</summary>
							<p className="path">{details}</p>
						</details>
					)}
				</div>
			)}
		</div>
	);
}

import { useWords } from "../i18n";
import { modelsStop } from "../models";
import type { Check } from "../project";
import { Icon } from "./icons";

/** The language models stayed at work while the world sleeps: why it is said, the button and what came of it. */
export function StopModels({ check: { data, busy, refused, perform } }: { check: Check }) {
	const { t } = useWords();
	const stop = modelsStop(data?.modelsLeft ?? null, busy);
	if (!stop) {
		return null;
	}
	const { word, args, tone, button } = stop;
	return (
		<div className="stop-models">
			{refused?.order.kind === "stopModels" && <p className="tone-error">{t("sleep.error", { details: refused.details })}</p>}
			<p className={tone === "quiet" ? undefined : `tone-${tone}`}>{t(word, args)}</p>
			{/* Not `disabled`: it would lose the focus of the keyboard while they are being stopped. */}
			<button
				type="button"
				className="secondary action"
				aria-disabled={button !== "open"}
				onClick={() => button === "open" && perform({ kind: "stopModels" })}
			>
				{button !== "open" && <Icon name={button === "stopping" ? "checking" : "lock"} size={20} />}
				<span>{t("home.stopModels")}</span>
			</button>
		</div>
	);
}

import { useWords } from "../i18n";
import type { Check } from "../project";

/** What a page says while there is no project to speak of. */
export function Unready({ check: { data, failure } }: { check: Check }) {
	const { t } = useWords();
	const word = data ? "home.noRoot" : !failure ? "home.checking" : failure.kind === "noCore" ? "diag.noCoreText" : "home.error";
	return (
		<section className="panel">
			<p>{t(word)}</p>
		</section>
	);
}

import { ofJob } from "../button";
import { useWords, type WordArgs, type WordKey } from "../i18n";
import type { Check } from "../project";
import { serverJob, worldWord } from "../setup";
import { Icon, type IconName } from "./icons";
import { AsideLoads } from "./LlmCard";

interface Line {
	word: WordKey;
	args?: WordArgs;
	icon: IconName;
	tone: string;
}

/** Only what is installed, or why that cannot be said: whether the server runs is told by the Home page. */
function line({ data, checking }: Check): Line {
	if (checking) {
		return { word: "footer.checking", icon: "checking", tone: "quiet" };
	}
	if (!data) {
		return { word: "footer.error", icon: "missing", tone: "error" };
	}
	const { world, ready, clientReady, remarks, partsReady, partsTotal } = data.verdict;
	if (world === "noRoot") {
		return { word: "footer.noRoot", icon: "missing", tone: "error" };
	}
	const job = serverJob(data.setup);
	if (job) {
		return { word: ofJob(job, "footer.installing", "footer.updating", "footer.repairing"), icon: "checking", tone: "quiet" };
	}
	if (world === "noStartFile" || world === "updating" || world === "halfWorld") {
		return { word: worldWord(data), icon: "attention", tone: "attention" };
	}
	if (!ready) {
		return { word: "footer.notReady", args: { done: partsReady, total: partsTotal }, icon: "attention", tone: "attention" };
	}
	if (!clientReady) {
		return { word: "footer.noClient", icon: "attention", tone: "attention" };
	}
	return remarks.length > 0
		? { word: "footer.remarks", icon: "attention", tone: "attention" }
		: { word: "footer.ready", icon: "ok", tone: "ok" };
}

export function Footer({ check }: { check: Check }) {
	const { t } = useWords();
	const { word, args, icon, tone } = line(check);
	return (
		<footer className="footer">
			<span className={`footer-state tone-${tone}`} role="status">
				<Icon name={icon} size={20} />
				<span>{t(word, args)}</span>
			</span>
			<AsideLoads data={check.data} />
			{check.data && <span className="version">v{check.data.version}</span>}
		</footer>
	);
}

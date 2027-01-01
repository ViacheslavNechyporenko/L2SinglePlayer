import type { Screen } from "../App";
import { useWords, type WordKey } from "../i18n";
import { Icon, type IconName } from "./icons";

/** No screen - the section comes in a later version. */
const SECTIONS: { word: WordKey; icon: IconName; screen?: Screen }[] = [
	{ word: "nav.home", icon: "home", screen: "home" },
	{ word: "nav.world", icon: "world", screen: "world" },
	{ word: "nav.mind", icon: "mind", screen: "mind" },
	{ word: "nav.saves", icon: "saves" },
	{ word: "nav.settings", icon: "settings", screen: "settings" },
	{ word: "nav.setup", icon: "install", screen: "setup" },
	{ word: "nav.diagnostics", icon: "diagnostics", screen: "diagnostics" },
	{ word: "nav.support", icon: "support", screen: "support" },
	{ word: "nav.about", icon: "about", screen: "about" },
];

export function SideMenu({ screen, onScreen }: { screen: Screen; onScreen: (screen: Screen) => void }) {
	const { t } = useWords();
	return (
		<nav className="side-menu" aria-label={t("app.menu")}>
			{SECTIONS.map(({ word, icon, screen: target }) => (
				<button
					key={word}
					type="button"
					aria-disabled={target ? undefined : true}
					aria-current={target === screen ? "page" : undefined}
					onClick={target && (() => onScreen(target))}
				>
					<Icon name={icon} />
					<span className="label">{t(word)}</span>
					{!target && <span className="later">{t("app.later")}</span>}
				</button>
			))}
		</nav>
	);
}

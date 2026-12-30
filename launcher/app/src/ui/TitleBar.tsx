import { invoke, isTauri } from "@tauri-apps/api/core";
import { getCurrentWindow, type Window } from "@tauri-apps/api/window";
import { useEffect, useState } from "react";
import mark from "../assets/mark.svg";
import { useWords, type Lang } from "../i18n";
import { hideToClock, trayHint, type TrayHint } from "../windows";
import { Icon } from "./icons";

const LANGS = [
	{ lang: "ru", short: "RU", name: "app.langRu" },
	{ lang: "en", short: "EN", name: "app.langEn" },
] as const;

/** Whether the window fills the screen; a double click on the bar and Win + Up change it too. */
function useMaximized(): boolean {
	const [maximized, setMaximized] = useState(false);
	useEffect(() => {
		if (!isTauri()) {
			return;
		}
		const look = () => void getCurrentWindow().isMaximized().then(setMaximized);
		look();
		window.addEventListener("resize", look);
		return () => window.removeEventListener("resize", look);
	}, []);
	return maximized;
}

/** Nothing to act on in a browser (development). */
function act(action: (window: Window) => Promise<void>): () => void {
	return () => {
		if (isTauri()) {
			void action(getCurrentWindow());
		}
	};
}

/** Into the icon by the clock. Without an icon the core minimizes the window itself; if it could not even answer, it is done here: the
 * button never does nothing. */
function toTheClock(hint: TrayHint): (window: Window) => Promise<void> {
	return (window) => hideToClock(hint, (once) => invoke<boolean>("hide_to_tray", { hint: once })).catch(() => window.minimize());
}

interface Props {
	onLang: (lang: Lang) => void;
	/** "Minimize" hides the launcher in its icon by the clock. */
	toClock: boolean;
	badge?: string;
}

/** The own frame of the window. Dragging and the double click are done by Tauri (drag region "deep": all but the buttons). */
export function TitleBar({ onLang, toClock, badge }: Props) {
	const { lang, t } = useWords();
	const maximized = useMaximized();
	const minimize = t(toClock ? "app.minimizeToClock" : "app.minimize");
	return (
		<header className="title-bar" data-tauri-drag-region="deep">
			<img className="mark" src={mark} alt="" width={36} height={36} draggable={false} />
			<span className="app-name">{t("app.name")}</span>
			{badge && <span className="badge">{badge}</span>}
			<div className="langs" role="group" aria-label={t("app.langLabel")}>
				{LANGS.map((one) => (
					<button
						key={one.lang}
						type="button"
						aria-pressed={one.lang === lang}
						aria-label={`${one.short}, ${t(one.name)}`}
						onClick={() => onLang(one.lang)}
					>
						{one.short}
					</button>
				))}
			</div>
			{(isTauri() || badge) && (
				<div className="window-buttons">
					<button
						type="button"
						aria-label={minimize}
						title={minimize}
						onClick={act(toClock ? toTheClock(trayHint(t)) : (window) => window.minimize())}
					>
						<Icon name="minimize" />
					</button>
					<button
						type="button"
						aria-label={t(maximized ? "app.restore" : "app.maximize")}
						title={t(maximized ? "app.restore" : "app.maximize")}
						onClick={act((window) => window.toggleMaximize())}
					>
						<Icon name={maximized ? "restore" : "maximize"} />
					</button>
					<button type="button" className="close" aria-label={t("app.close")} title={t("app.close")} onClick={act((window) => window.close())}>
						<Icon name="close" />
					</button>
				</div>
			)}
		</header>
	);
}

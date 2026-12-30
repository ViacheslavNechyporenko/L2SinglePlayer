// "Settings", the tab "Launcher": where the launcher goes when it is minimized and which windows the world shows (src\windows.ts).
import { useId, type ReactNode } from "react";
import { useWords } from "../i18n";
import { Icon } from "./icons";

export interface WindowsChoice {
	/** "Minimize" hides the launcher in its icon by the clock. */
	toClock: boolean;
	onToClock: (toClock: boolean) => void;
	/** The servers and the language models show their windows. */
	servers: boolean;
	onServers: (servers: boolean) => void;
}

function Switch({ on, onChange, name, children }: { on: boolean; onChange: (on: boolean) => void; name: string; children: ReactNode }) {
	const id = useId();
	return (
		<div className="actions">
			<button
				type="button"
				role="switch"
				className="setting-switch updates-switch"
				aria-checked={on}
				aria-describedby={`${id}-note`}
				onClick={() => onChange(!on)}
			>
				<span className="setting-knob" aria-hidden="true" />
				<span>{name}</span>
			</button>
			<div id={`${id}-note`} className="action-note">
				{children}
			</div>
		</div>
	);
}

export function WindowsCard({ toClock, onToClock, servers, onServers }: WindowsChoice) {
	const { t } = useWords();
	return (
		<section className="panel card">
			<h2>
				<Icon name="restore" size={28} />
				<span>{t("windows.title")}</span>
			</h2>
			<Switch on={toClock} onChange={onToClock} name={t("windows.toClock")}>
				<p>{t(toClock ? "windows.toClock.on" : "windows.toClock.off")}</p>
			</Switch>
			<Switch on={servers} onChange={onServers} name={t("windows.servers")}>
				<p>{t(servers ? "windows.servers.on" : "windows.servers.off")}</p>
				<p>{t("windows.servers.when")}</p>
				{!servers && <p>{t("windows.servers.models")}</p>}
			</Switch>
		</section>
	);
}

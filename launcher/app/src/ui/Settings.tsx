import { useEffect, useId, useState, type KeyboardEvent } from "react";
import { pageTabs } from "../authorPages";
import { useWords } from "../i18n";
import type { Check } from "../project";
import type { WorldScreen } from "../worldState";
import { AdminCard } from "./AdminCard";
import { AuthorSettings } from "./AuthorSettings";
import { Icon } from "./icons";
import type { LauncherUpdates } from "./NewLauncher";
import { PageHead } from "./PageHead";
import { ServerMemoryCard } from "./ServerMemoryCard";
import { Rates } from "./settings/Rates";
import { PageButton } from "./settings/shared";
import { UpdatesCard, type Updates } from "./SetupUpdate";
import { Unready } from "./Unready";
import { VoiceCard } from "./VoiceCard";
import { WindowsCard, type WindowsChoice } from "./WindowsCard";

interface Props {
	check: Check;
	/** Whether the launcher asks about the memory before the world wakes. */
	asks: boolean;
	onAsks: (asks: boolean) => void;
	windows: WindowsChoice;
	/** Whether the launcher asks GitHub about new versions at its start, and what it said of the project. */
	updates: Updates;
	/** What it said of the launcher itself. */
	launcher: LauncherUpdates;
	/** A tab that shows the live world is picked, or not: only then the server is asked. */
	onAuthor: (picked: boolean) => void;
	/** Grows with every press on another page that leads to the card of the memory: it is the first one of the tab "Launcher". */
	memoryAsked: number;
	/** The live world with its parts and actions (useWorldState, App.tsx). */
	world: WorldScreen;
}

const LAUNCHER = "launcher";
const RATES = "rates";
/** These show nothing of the live world. */
const OWN_TABS = [LAUNCHER, RATES] as const;

/** Development only: &tab=traders beside &screen=settings opens the page on this tab. */
function firstTab(): string {
	return (import.meta.env.DEV && new URLSearchParams(location.search).get("tab")) || LAUNCHER;
}

function QuestionCard({ asks, onAsks }: Pick<Props, "asks" | "onAsks">) {
	const { t } = useWords();
	return (
		<section className="panel card">
			<h2>
				<Icon name="world" size={28} />
				<span>{t("ask.title")}</span>
			</h2>
			<div className="actions">
				{/* It stays when there is nothing to bring back: a button that goes away takes the focus with it. */}
				<button type="button" className="secondary action" aria-disabled={asks} onClick={() => asks || onAsks(true)}>
					<span>{t("ask.again")}</span>
				</button>
				<p className="action-note" role="status">
					{t(asks ? "ask.on" : "ask.off")}
				</p>
			</div>
		</section>
	);
}

function LauncherTab({ check, asks, onAsks, windows, updates, launcher }: Pick<Props, "check" | "asks" | "onAsks" | "windows" | "updates" | "launcher">) {
	const { data } = check;
	const memory = data?.serverMemory;
	return memory ? (
		<>
			<ServerMemoryCard check={check} memory={memory} />
			<VoiceCard check={check} state={data} />
			{data.admins && <AdminCard check={check} view={data.admins} />}
			<QuestionCard asks={asks} onAsks={onAsks} />
			<WindowsCard {...windows} />
			<UpdatesCard state={data} updates={updates} launcher={launcher} />
		</>
	) : (
		<>
			<Unready check={check} />
			{/* A new launcher may be the very thing that helps. */}
			{data && <UpdatesCard state={data} updates={updates} launcher={launcher} />}
		</>
	);
}

/**
 * "Launcher" and "Rates" (ADR-2002) first, then the tabs of the author's page settings.html in his order (ADR-2001). The head and the tabs stay in place, a
 * tab longer than the window scrolls inside (styles.css ".section-fill"). All panels are always here: what is typed in them stays.
 */
export function Settings({ check, asks, onAsks, windows, updates, launcher, onAuthor, memoryAsked, world }: Props) {
	const { t } = useWords();
	const id = useId();
	const [picked, setPicked] = useState(firstTab);
	const tabs = [...OWN_TABS, ...pageTabs(world.settings.view?.settings.rows ?? [])] as const;
	// "Other" goes away with the last key of a tab the launcher does not know.
	const tab = tabs.find((one) => one === picked) ?? LAUNCHER;
	const asksWorld = tab !== LAUNCHER && tab !== RATES && tab !== "phantoms";
	useEffect(() => onAuthor(asksWorld), [onAuthor, asksWorld]);
	useEffect(() => {
		if (memoryAsked > 0) {
			setPicked(LAUNCHER);
			document.getElementById(`${id}-panel-${LAUNCHER}`)?.scrollTo(0, 0);
			document.getElementById(`${id}-tab-${LAUNCHER}`)?.focus();
		}
	}, [id, memoryAsked]);
	const move = (event: KeyboardEvent<HTMLButtonElement>) => {
		const step = event.key === "ArrowRight" ? 1 : event.key === "ArrowLeft" ? -1 : 0;
		if (step === 0) {
			return;
		}
		event.preventDefault();
		const next = tabs[(tabs.indexOf(tab) + step + tabs.length) % tabs.length]!;
		setPicked(next);
		document.getElementById(`${id}-tab-${next}`)?.focus();
	};
	return (
		<section className="section section-fill settings-screen">
			<PageHead title={t("nav.settings")} subtitle={t("settings.subtitle")}>
				<PageButton check={check} page="settings" word="page.open" className="page-button-head" />
			</PageHead>
			<div className="tabs" role="tablist" aria-label={t("authorTab.tabs")}>
				{tabs.map((one) => (
					<button
						key={one}
						type="button"
						role="tab"
						id={`${id}-tab-${one}`}
						className="tab"
						aria-selected={one === tab}
						aria-controls={`${id}-panel-${one}`}
						tabIndex={one === tab ? 0 : -1}
						onClick={() => setPicked(one)}
						onKeyDown={move}
					>
						{t(`authorTab.${one}`)}
					</button>
				))}
			</div>
			<div className="tab-panels">
				{tabs.map((one) => (
					<div
						key={one}
						role="tabpanel"
						id={`${id}-panel-${one}`}
						className="tab-panel tab-panel-scroll"
						aria-labelledby={`${id}-tab-${one}`}
						inert={one !== tab}
					>
						{one === LAUNCHER ? (
							<LauncherTab check={check} asks={asks} onAsks={onAsks} windows={windows} updates={updates} launcher={launcher} />
						) : one === RATES ? (
							<Rates check={check} />
						) : (
							<AuthorSettings check={check} world={world} tab={one} />
						)}
					</div>
				))}
			</div>
		</section>
	);
}

// The screen "Intelligence" (ADR-2001): the author's page ai.html on five tabs. Four show the living world and say in one line what is
// missing when there is none; "Models on this PC" works always. All panels lie one over another and scroll inside.
import { useCallback, useId, useState, type KeyboardEvent } from "react";
import { pageLook } from "../authorPages";
import { clockOf } from "../authorSettings";
import { useWords } from "../i18n";
import { MIND_TABS, needOf, type Drafts, type MindTab, type Need } from "../mind";
import type { Check, Pages } from "../project";
import type { WorldScreen } from "../worldState";
import { Icon } from "./icons";
import { useActs, type Acts } from "./mind/acts";
import { BotsTab } from "./mind/BotsTab";
import { CloudTab } from "./mind/CloudTab";
import { CompanionsTab } from "./mind/CompanionsTab";
import { LocalTab } from "./mind/LocalTab";
import { MentorTab } from "./mind/MentorTab";
import { NoPart } from "./mind/pieces";
import { PageHead } from "./PageHead";
import { Unready } from "./Unready";

export function initialTab(): MindTab {
	const asked = import.meta.env.DEV && new URLSearchParams(location.search).get("tab");
	return MIND_TABS.find((tab) => tab === asked) ?? "bots";
}

/** The author's page itself, in the browser. */
function OpenPage({ check, pages }: { check: Check; pages: Pages }) {
	const { t } = useWords();
	const { state, port, occupiedBy } = pages;
	const { refused, perform } = check;
	const { open, opens, sleeps, why } = pageLook(state, check, "ai");
	const failed = refused?.order.kind === "page" && refused.order.page === "ai";
	return (
		<div className="mind-open">
			{failed && (
				<p className="tone-error" role="alert">
					{t("page.refused", { details: refused.details })}
				</p>
			)}
			<button
				type="button"
				className="secondary action"
				aria-disabled={!open}
				title={t(why, { port, name: occupiedBy })}
				onClick={() => open && perform({ kind: "page", page: "ai" })}
			>
				{!open && <Icon name={opens ? "checking" : "lock"} size={20} />}
				<span>{t(opens ? "page.opening" : sleeps ? "page.wakeFirst" : "page.open")}</span>
			</button>
		</div>
	);
}

function Missing({ need }: { need: Need }) {
	const { t } = useWords();
	const args = need.kind === "failed" ? { details: need.details } : "port" in need ? { port: need.port ?? "" } : {};
	return (
		<section className="panel">
			<p className={need.kind === "loading" ? "tone-quiet" : "tone-attention"} role="status">
				{t(`mind.need.${need.kind}`, args)}
			</p>
		</section>
	);
}

/** Why the buttons are closed for longer than a moment: lies over the bottom of the tab, so that nothing moves under the mouse. */
function Waiting({ acts, world }: { acts: Acts; world: WorldScreen }) {
	const { t } = useWords();
	const view = world.settings.view;
	if (view?.stale) {
		return (
			<p className="mind-waiting tone-attention" role="status">
				{t("mind.stale", { time: clockOf(view.at) })}
			</p>
		);
	}
	return acts.at === "test" || acts.at === "models" ? (
		<p className="mind-waiting" role="status">
			{t("mind.waitCloud")}
		</p>
	) : null;
}

interface Props {
	check: Check;
	world: WorldScreen;
	shown: boolean;
	/** Kept by App: other pages lead to the tab of the models. */
	tab: MindTab;
	onTab: (tab: MindTab) => void;
	/** The page "Setup". */
	onSetup: () => void;
}

export function Mind({ check, world, shown, tab, onTab, onSetup }: Props) {
	const { t } = useWords();
	const id = useId();
	// What is typed into the settings of the cloud outlives a walk to another tab. The key is never here: KeyCard.
	const [drafts, setAllDrafts] = useState<Drafts>({});
	const setDrafts = useCallback((change: (all: Drafts) => Drafts) => setAllDrafts(change), []);
	// "Cloud" names those who spend the tokens.
	const acts = useActs(world, shown && (tab === "bots" || tab === "cloud"));
	const { view, failure } = world.settings;

	const move = (event: KeyboardEvent<HTMLButtonElement>) => {
		const step = event.key === "ArrowRight" ? 1 : event.key === "ArrowLeft" ? -1 : 0;
		if (step === 0) {
			return;
		}
		event.preventDefault();
		const next = MIND_TABS[(MIND_TABS.indexOf(tab) + step + MIND_TABS.length) % MIND_TABS.length]!;
		onTab(next);
		document.getElementById(`${id}-tab-${next}`)?.focus();
	};

	const content = (one: MindTab) => {
		const need = needOf(view, failure, one);
		if (need) {
			return <Missing need={need} />;
		}
		const { cloud } = acts.parts;
		switch (one) {
			case "bots":
				return <BotsTab acts={acts} />;
			case "cloud":
				return cloud ? (
					<CloudTab acts={acts} cloud={cloud} shown={shown && tab === "cloud"} drafts={drafts} setDrafts={setDrafts} />
				) : (
					<section className="panel">
						<NoPart part={cloud} word="mind.none.cloud" />
					</section>
				);
			case "mentor":
				return <MentorTab acts={acts} drafts={drafts} setDrafts={setDrafts} />;
			case "companions":
				return <CompanionsTab acts={acts} />;
			case "local":
				return <LocalTab check={check} world={world} onSetup={onSetup} />;
		}
	};

	const pages = check.data?.pages;
	return (
		<section className="section section-fill mind">
			<PageHead title={t("nav.mind")} subtitle={t("page.ai.subtitle")}>
				{pages && <OpenPage check={check} pages={pages} />}
			</PageHead>
			{!pages ? (
				<Unready check={check} />
			) : (
				<>
					<div className="tabs" role="tablist" aria-label={t("mind.tabs")}>
						{MIND_TABS.map((one) => (
							<button
								key={one}
								type="button"
								role="tab"
								id={`${id}-tab-${one}`}
								className="tab"
								aria-selected={one === tab}
								aria-controls={`${id}-panel-${one}`}
								tabIndex={one === tab ? 0 : -1}
								onClick={() => onTab(one)}
								onKeyDown={move}
							>
								{t(`mind.tab.${one}`)}
							</button>
						))}
					</div>
					<div className="tab-panels">
						{MIND_TABS.map((one) => (
							<div
								key={one}
								role="tabpanel"
								id={`${id}-panel-${one}`}
								className="tab-panel tab-panel-scroll"
								aria-labelledby={`${id}-tab-${one}`}
								inert={one !== tab}
							>
								{content(one)}
							</div>
						))}
						{tab !== "local" && <Waiting acts={acts} world={world} />}
					</div>
				</>
			)}
		</section>
	);
}

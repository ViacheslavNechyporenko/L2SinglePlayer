import { useId } from "react";
import { pageLook } from "../authorPages";
import { useWords, type WordKey } from "../i18n";
import type { Check, PageName, Pages } from "../project";
import { Icon } from "./icons";
import { PageHead } from "./PageHead";
import { PageButton } from "./settings/shared";
import { Unready } from "./Unready";

const POINTS: WordKey[] = ["page.map.bots", "page.map.find", "page.map.roads"];

interface Card {
	page: PageName;
	name: WordKey;
	about: WordKey;
}

const PLAYER_CARDS: Card[] = [
	{ page: "rank", name: "page.rank.name", about: "page.rank.about" },
	{ page: "quests", name: "page.quests.name", about: "page.quests.about" },
];

const DEVELOPER_CARDS: Card[] = [
	{ page: "textbook", name: "page.textbook.name", about: "page.textbook.about" },
	{ page: "dungeonLab", name: "page.dungeonLab.name", about: "page.dungeonLab.about" },
	{ page: "raidLab", name: "page.raidLab.name", about: "page.raidLab.about" },
];

function OpenButton({ check, pages }: { check: Check; pages: Pages }) {
	const { t } = useWords();
	const id = useId();
	const { state, port, occupiedBy } = pages;
	const { refused, perform } = check;
	const { open, opens, sleeps, why } = pageLook(state, check, "map");
	const word = opens ? "page.opening" : sleeps ? "page.wakeFirst" : "page.open";
	return (
		<div className="actions">
			<button
				type="button"
				className="primary action"
				aria-disabled={!open}
				aria-describedby={id}
				onClick={() => open && perform({ kind: "page", page: "map" })}
			>
				{!open && <Icon name={opens ? "checking" : "lock"} size={20} />}
				<span>{t(word)}</span>
			</button>
			<div id={id} className="action-note">
				<p>{t(why, { port, name: occupiedBy })}</p>
				{refused?.order.kind === "page" && refused.order.page === "map" && (
					<p className="tone-error">{t("page.refused", { details: refused.details })}</p>
				)}
			</div>
		</div>
	);
}

/** Why a page does not open is said once, beside the button of the map. */
function Cards({ check, cards }: { check: Check; cards: Card[] }) {
	const { t } = useWords();
	return (
		<div className="page-cards">
			{cards.map(({ page, name, about }) => (
				<section key={page} className="panel page-card">
					<h3>{t(name)}</h3>
					<p>{t(about)}</p>
					<PageButton check={check} page={page} word="page.open" />
				</section>
			))}
		</div>
	);
}

/** The pages of the game server that open in the browser: the map of the world first, then what is told of it, then the tools. */
export function WebPage({ check }: { check: Check }) {
	const { t } = useWords();
	return (
		<section className="section">
			<PageHead title={t("nav.world")} subtitle={t("page.map.subtitle")} />
			{check.data?.pages ? (
				<>
					<section className="panel card">
						<h2>
							<Icon name="world" size={28} />
							<span>{t("page.map.name")}</span>
						</h2>
						<ul className="points">
							{POINTS.map((point) => (
								<li key={point}>{t(point)}</li>
							))}
						</ul>
						<OpenButton check={check} pages={check.data.pages} />
					</section>
					<Cards check={check} cards={PLAYER_CARDS} />
					<h2 className="page-group">{t("page.developer")}</h2>
					<Cards check={check} cards={DEVELOPER_CARDS} />
				</>
			) : (
				<Unready check={check} />
			)}
		</section>
	);
}

// One tab of the author's page settings.html (ADR-2001): his explanation, the keys of life.ini in the order of the server (on the tab
// "server" - under his headings), then his blocks. What is not in the live world's answer is said so, as on his page; on a world that does not live the keys are only read.
import type { ReactNode } from "react";
import { blockPages, blocksOf, blockTitle, type PageTab } from "../authorPages";
import { isMix, rowsOfTab, type AuthorScreen, type Row } from "../authorSettings";
import { useWords } from "../i18n";
import type { Check } from "../project";
import type { WorldScreen } from "../worldState";
import { Crystals } from "./settings/Crystals";
import { SettingRows, SettingsState } from "./settings/SettingRows";
import { SevenSigns } from "./settings/SevenSigns";
import { About, PageButton } from "./settings/shared";
import { Traders } from "./settings/Traders";

interface Props {
	check: Check;
	world: WorldScreen;
	tab: PageTab;
}

function Rows({ screen, rows }: { screen: AuthorScreen; rows: Row[] }) {
	const { t } = useWords();
	return rows.length > 0 ? <SettingRows screen={screen} rows={rows} /> : <p className="tone-quiet">{t("pane.noKeys")}</p>;
}

/** The keys of the tab "server" under the headings of the author, and the page of a block that has one. */
function Blocks({ check, screen, rows }: { check: Check; screen: AuthorScreen; rows: Row[] }) {
	const { lang } = useWords();
	if (rows.length === 0) {
		return <Rows screen={screen} rows={rows} />;
	}
	return blocksOf(rows).map((block) => (
		<section className="author-block" key={block.title}>
			<h2>{blockTitle(lang, block.title)}</h2>
			<SettingRows screen={screen} rows={block.rows} />
			{blockPages(block.rows).map(({ page, word }) => (
				<PageButton key={page} check={check} page={page} word={word} />
			))}
		</section>
	));
}

function Mix({ screen, rows }: { screen: AuthorScreen; rows: Row[] }) {
	const { t } = useWords();
	return (
		<section className="author-block">
			<h2>{t("mix.title")}</h2>
			<About word="mix.about" />
			<Rows screen={screen} rows={rows} />
		</section>
	);
}

function paneOf({ check, world, tab }: Props, rows: Row[]): ReactNode {
	const screen = world.settings;
	switch (tab) {
		case "server":
			return (
				<>
					<About word="pane.server" />
					<Blocks check={check} screen={screen} rows={rowsOfTab(rows, "server")} />
					<SevenSigns world={world} />
				</>
			);
		case "traders":
			return <Traders world={world} />;
		case "bots": {
			const all = rowsOfTab(rows, "bots");
			return (
				<>
					<About word="pane.bots" />
					<Rows screen={screen} rows={all.filter((row) => !isMix(row))} />
					<Mix screen={screen} rows={all.filter(isMix)} />
					<Crystals check={check} world={world} />
				</>
			);
		}
		default:
			return <Rows screen={screen} rows={rowsOfTab(rows, "other")} />;
	}
}

export function AuthorSettings(props: Props) {
	const { t } = useWords();
	if (props.tab === "phantoms") {
		return <p className="tone-quiet">{t("pane.phantoms")}</p>;
	}
	const { view } = props.world.settings;
	return (
		<>
			<SettingsState screen={props.world.settings} />
			{view && view.settings.state !== "noRoot" && paneOf(props, view.settings.rows)}
		</>
	);
}

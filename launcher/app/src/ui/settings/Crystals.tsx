// The block "Crystallization" of the tab "Bot settings" (settings.html, ADR-0101, ADR-0103): the state of the owner's list, "read
// again", and the page of the list, which opens in the browser: it is a list with icons.
import { crystalsLine } from "../../authorPages";
import { useWords } from "../../i18n";
import type { Check } from "../../project";
import type { WorldScreen } from "../../worldState";
import { About, PageButton, ResultLine, useActing, usePart } from "./shared";

export function Crystals({ check, world }: { check: Check; world: WorldScreen }) {
	const { lang, t } = useWords();
	const [crystals, give] = usePart(world, "crystals");
	const { line, run } = useActing(world);
	const open = world.ready && world.busy === null && !!crystals;
	const reload = async () => {
		const { done, data } = await run({ kind: "crystalsReload" }, "crystals.doing", { done: "crystals.done", warning: "crystals.doneBadly" });
		if (done) {
			give(data);
		}
	};
	return (
		<section className="author-block">
			<h2>{t("crystals.title")}</h2>
			<p role="status" className={world.parts ? undefined : "tone-quiet"}>
				{world.parts ? crystalsLine(lang, crystals) : t("pane.asleep")}
			</p>
			<div className="author-actions">
				{world.parts && (
					<button type="button" className="primary author-button" aria-disabled={!open} onClick={() => open && void reload()}>
						{t("crystals.reload")}
					</button>
				)}
				<PageButton check={check} page="crystals" word="crystals.page" />
				<ResultLine line={line(lang)} />
			</div>
			<About word="crystals.about" />
		</section>
	);
}

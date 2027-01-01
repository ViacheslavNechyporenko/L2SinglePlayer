// The block "Seven Signs" of the tab "Server settings" (settings.html, ADR-0086, ADR-0108): the week, the registration opened by hand,
// the next period. Both change the week of the whole world at once, so both ask first, in the author's words.
import { useState } from "react";
import { signsLine, signsNextAsk, signsNextNote } from "../../authorPages";
import { useWords } from "../../i18n";
import { signsCan, type WorldScreen } from "../../worldState";
import { Question } from "../Question";
import { About, ResultLine, useActing, usePart } from "./shared";

type Step = "open" | "next";

export function SevenSigns({ world }: { world: WorldScreen }) {
	const { lang, t } = useWords();
	const [signs, give] = usePart(world, "signs");
	const { line, run } = useActing(world);
	const [asked, setAsked] = useState<Step | null>(null);
	const can = signsCan(signs);
	const free = world.ready && world.busy === null;
	const note = signsNextNote(lang, signs);
	const go = async (step: Step) => {
		const { done, data } = await run({ kind: step === "open" ? "signsOpen" : "signsNext" }, "signs.doing", {
			done: step === "open" ? "signs.openDone" : "signs.nextDone",
			warning: "acted.savedBut",
		});
		if (done) {
			give(data);
		}
	};
	const word = asked === "next" ? "signs.next" : "signs.open";
	return (
		<section className="author-block">
			<h2>{t("signs.title")}</h2>
			{world.parts ? (
				<>
					<p role="status">{signsLine(lang, signs)}</p>
					<div className="author-actions">
						<button type="button" className="primary author-button" aria-disabled={!free || !can.open} onClick={() => free && can.open && setAsked("open")}>
							{t(signs?.open === true ? "signs.isOpen" : "signs.open")}
						</button>
						<button type="button" className="secondary author-button" aria-disabled={!free || !can.next} onClick={() => free && can.next && setAsked("next")}>
							{t("signs.next")}
						</button>
						<ResultLine line={line(lang)} />
					</div>
					{note && <p className="tone-attention author-note">{note}</p>}
				</>
			) : (
				<p className="tone-quiet">{t("pane.asleep")}</p>
			)}
			<About word="signs.about" />
			{asked && (
				<Question
					icon="attention"
					title={t(word)}
					stay={t("signs.cancel")}
					go={t(word)}
					onGo={(close) => {
						close();
						void go(asked);
					}}
					onClosed={() => setAsked(null)}
				>
					<p>{asked === "next" ? signsNextAsk(lang, signs) : t("signs.askOpen")}</p>
				</Question>
			)}
		</section>
	);
}

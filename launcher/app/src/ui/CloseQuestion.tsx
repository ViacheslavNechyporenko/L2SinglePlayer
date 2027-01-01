import { invoke, isTauri } from "@tauri-apps/api/core";
import { closingAnswers, closingWords } from "../closing";
import { useWords, type WordKey } from "../i18n";
import type { ProjectState } from "../project";
import { serverJob } from "../setup";
import { offersSleep } from "../sleep";
import { Question } from "./Question";

interface Props {
	state: ProjectState | null;
	/** Another press is on its way: the world cannot be put to sleep at this moment. */
	waits: boolean;
	onStay: () => void;
	/** Put the world to sleep, then close. */
	onSleep: () => void;
	/** Stop the download, then close. */
	onStop: () => void;
}

/** Asked before the window closes while the world works or something is being set up. Esc is "stay". */
export function CloseQuestion({ state, waits, onStay, onSleep, onStop }: Props) {
	const { t } = useWords();
	const { title, text } = closingWords(state);
	const { go, stop } = closingAnswers(state);
	const close = () => {
		if (isTauri()) {
			void invoke("close_launcher");
		}
	};
	const answer = (word: WordKey, act: () => void) => ({
		word: t(word),
		onPress: (away: () => void) => {
			act();
			away();
		},
	});
	const sleeps = !serverJob(state?.setup) && offersSleep(state?.sleep ?? null);
	return (
		<Question
			icon="world"
			title={t(title)}
			stay={t("close.stay")}
			go={t(go)}
			onGo={close}
			more={[...(sleeps ? [answer("sleep.sleepAndClose", onSleep)] : []), ...(stop ? [answer(stop, onStop)] : [])]}
			waits={waits}
			onClosed={onStay}
		>
			{text.map((word) => (
				<p key={word}>{t(word)}</p>
			))}
		</Question>
	);
}

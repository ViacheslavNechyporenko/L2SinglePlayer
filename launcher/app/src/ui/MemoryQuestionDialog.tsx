import { useRef } from "react";
import { useWords } from "../i18n";
import { roundGb, shortageArgs } from "../memory";
import type { MemoryQuestion } from "../project";
import { Question } from "./Question";

interface Props {
	question: MemoryQuestion;
	onCancel: () => void;
	/** `never` - the player does not want this question any more. */
	onAnyway: (never: boolean) => void;
}

/** Asked instead of the start when the memory may be not enough. Esc is "cancel". */
export function MemoryQuestionDialog({ question, onCancel, onAnyway }: Props) {
	const { t } = useWords();
	const anyway = useRef(false);
	const never = useRef<HTMLInputElement>(null);
	const programs = question.programs.map(({ name, bytes }) => t("shortage.program", { name, gb: roundGb(bytes) }));
	const closed = () => (anyway.current ? onAnyway(never.current?.checked ?? false) : onCancel());
	return (
		<Question
			icon="attention"
			title={t("shortage.title")}
			stay={t("shortage.cancel")}
			go={t("shortage.anyway")}
			onGo={(close) => {
				anyway.current = true;
				close();
			}}
			onClosed={closed}
		>
			<p>{t("shortage.need", shortageArgs(question))}</p>
			<p>{programs.length > 0 ? t("shortage.programs", { list: programs }) : t("shortage.close")}</p>
			<label className="check">
				<input ref={never} type="checkbox" />
				<span>{t("shortage.never")}</span>
			</label>
		</Question>
	);
}

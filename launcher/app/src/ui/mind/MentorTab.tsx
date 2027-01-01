// The mentor of the bots and the agent: what they do, what they spend, what the agent found out - with the word of the owner about
// every guide - and their settings.
import { useId, useState } from "react";
import { isWordKey, useWords, type Translate, type WordKey } from "../../i18n";
import { guideFacts, questNumber, usdText, type GuideFact } from "../../mind";
import { guideActs, type AgentGuide, type AgentPart, type CloudPart, type TutorPart } from "../../worldState";
import { Note, type Acts } from "./acts";
import { CloudForm, type CloudDrafts } from "./CloudForm";
import { Bar, Card, Journal, NoPart, Press } from "./pieces";

function reasonOf(t: Translate, reason: string | null | undefined): string {
	return t("mind.tutor.off", { reason: reason?.trim() || t("mind.tutor.noReason") });
}

function Tutor({ tutor }: { tutor: TutorPart | null | undefined }) {
	const { t } = useWords();
	const drives = tutor?.drives ?? [];
	return (
		<Card icon="mind" title={t("mind.tutor.title")}>
			{tutor ? (
				<>
					<p className={tutor.on ? "tone-ok" : "tone-attention"}>
						{tutor.on ? t(tutor.all ? "mind.tutor.all" : "mind.tutor.chosen") : reasonOf(t, tutor.reason)}
					</p>
					<Bar label={t("mind.tutor.hour")} used={tutor.usdHour ?? 0} limit={tutor.limitHour} show={usdText} />
					<Bar label={t("mind.tutor.day")} used={tutor.usdDay ?? 0} limit={tutor.limitDay} show={usdText} />
					<p>{drives.length > 0 ? t("mind.tutor.drives", { names: drives.join("; ") }) : t("mind.tutor.nobody")}</p>
					<h3>{t("mind.tutor.journal")}</h3>
					<Journal rows={tutor.journal ?? []} none="mind.journal.none" />
				</>
			) : (
				<NoPart part={tutor} word="mind.none.tutor" />
			)}
		</Card>
	);
}

function factText(t: Translate, fact: GuideFact): string {
	const { kind, ...args } = fact;
	return t(`mind.guide.${kind}`, args);
}

const ACT_WORDS: Record<ReturnType<typeof guideActs>[number], WordKey> = {
	approve: "mind.guide.approve",
	reject: "mind.guide.reject",
	again: "mind.guide.again",
};

function Guide({ acts, guide }: { acts: Acts; guide: AgentGuide }) {
	const { t } = useWords();
	const { kind, id, name = "", text } = guide;
	const title = kind === "raid" ? t("mind.guide.raid", { name }) : t("mind.guide.quest", { id, name });
	const state = `mind.guide.state.${guide.state}`;
	const facts = guideFacts(guide).map((fact) => factText(t, fact));
	return (
		<li className="mind-guide">
			<p>
				<strong>{title}</strong>
				<span className={`mind-guide-state mind-guide-${guide.state}`}>{isWordKey(state) ? t(state) : guide.words}</span>
			</p>
			{facts.length > 0 && <p className="mind-small tone-quiet">{facts.join("; ")}</p>}
			{text && <p>{text}</p>}
			{(guide.steps ?? []).map((step, index) => (
				<p key={index} className="mind-step">
					{step}
				</p>
			))}
			<div className="mind-row">
				{guideActs(guide).map((act) => (
					<Press
						key={act}
						look={act === "approve" ? "primary" : act === "reject" ? "danger" : "secondary"}
						closed={acts.closed}
						label={t("mind.bot.of", { action: t(ACT_WORDS[act]), name: title })}
						onPress={() => void acts.run("agent", { kind: "agent", act, guide: kind, id }, title)}
					>
						{t(ACT_WORDS[act])}
					</Press>
				))}
				{acts.said.agent?.name === title && <Note acts={acts} place="agent" good={() => t("mind.agent.taken")} />}
			</div>
		</li>
	);
}

function QuestFirst({ acts }: { acts: Acts }) {
	const { t } = useWords();
	const field = useId();
	const [text, setText] = useState("");
	const id = questNumber(text);
	const send = () => {
		if (id !== null) {
			void acts.run("agent", { kind: "agent", act: "quest", id });
		}
	};
	return (
		<div className="mind-row">
			<label htmlFor={field}>{t("mind.agent.quest")}</label>
			<input
				id={field}
				className="setting-input mind-quest"
				inputMode="numeric"
				autoComplete="off"
				maxLength={10}
				value={text}
				aria-invalid={text.trim() !== "" && id === null}
				onChange={(event) => setText(event.currentTarget.value)}
				onKeyDown={(event) => {
					if (event.key === "Enter" && !acts.closed) {
						event.preventDefault();
						send();
					}
				}}
			/>
			<Press closed={acts.closed || id === null} onPress={send}>
				{t("mind.agent.first")}
			</Press>
			{text.trim() !== "" && id === null ? (
				<p className="mind-note tone-attention" role="status">
					{t("mind.agent.notQuest")}
				</p>
			) : (
				// The answer about a guide stands at the guide.
				!acts.said.agent?.name && <Note acts={acts} place="agent" good={() => t("mind.agent.taken")} />
			)}
		</div>
	);
}

function Agent({ acts, agent }: { acts: Acts; agent: AgentPart | null | undefined }) {
	const { t } = useWords();
	if (!agent) {
		return (
			<Card title={t("mind.agent.title")}>
				<NoPart part={agent} word="mind.none.agent" />
			</Card>
		);
	}
	const guides = agent.guides ?? [];
	const queue = agent.queue ?? [];
	const now = agent.now ?? [];
	return (
		<Card title={t("mind.agent.title")}>
			<p className={agent.on ? "tone-ok" : "tone-attention"}>{agent.on ? t("mind.agent.on", { count: agent.steps ?? 0 }) : reasonOf(t, agent.reason)}</p>
			{now.length === 0 ? <p>{t("mind.agent.free")}</p> : now.map((text, index) => <p key={index} className="mind-now">{t("mind.agent.now", { text })}</p>)}
			<QuestFirst acts={acts} />
			<h3>{t("mind.agent.guides")}</h3>
			<p className="mind-small tone-quiet">{t("mind.agent.rule")}</p>
			{guides.length === 0 ? (
				<p className="tone-quiet">{t("mind.agent.noGuides")}</p>
			) : (
				<ul className="mind-guides">
					{guides.map((guide) => (
						<Guide key={`${guide.kind} ${guide.id}`} acts={acts} guide={guide} />
					))}
				</ul>
			)}
			<h3>{t("mind.agent.queue")}</h3>
			<Journal
				rows={queue.map(({ now: works, id, name = "", taken = 0, done = 0, dropped = 0 }) =>
					t(works ? "mind.agent.queuedNow" : "mind.agent.queued", { id: String(id), name, taken, done, dropped }),
				)}
				none="mind.agent.noQueue"
			/>
			<h3>{t("mind.agent.journal")}</h3>
			<Journal rows={agent.journal ?? []} none="mind.journal.none" />
		</Card>
	);
}

/** The settings go with the part "cloud": both forms write the same keys of life.ini. */
export function MentorTab({ acts, drafts, setDrafts }: CloudDrafts & { acts: Acts }) {
	const { t } = useWords();
	const { tutor, agent } = acts.parts;
	const cloud: CloudPart | null | undefined = acts.parts.cloud;
	return (
		<>
			<Tutor tutor={tutor} />
			<Agent acts={acts} agent={agent} />
			{cloud ? (
				<CloudForm acts={acts} cloud={cloud} group="mentor" title={t("mind.mentorForm.title")} drafts={drafts} setDrafts={setDrafts} />
			) : (
				<Card title={t("mind.mentorForm.title")}>
					<NoPart part={cloud} word="mind.none.cloud" />
				</Card>
			)}
		</>
	);
}

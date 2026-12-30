import { useEffect, useRef, type ReactNode } from "react";
import { offersEntry } from "../client";
import { isWordKey, useWords, type WordKey } from "../i18n";
import { databaseWord } from "../localDatabase";
import type { Activity, Check, Component, DatabaseService, Fix, LocalDatabase, Message, PortService, ProjectState } from "../project";
import { isRepair } from "../repair";
import type { BotReport } from "../report";
import { serverJob } from "../setup";
import { EntryBlock, Fixes } from "./ClientCard";
import { FilePath } from "./FilePath";
import { LAUNCHER_COMMAND, WIZARD_FILE } from "./files";
import { Icon, type IconName } from "./icons";
import { PageHead } from "./PageHead";
import { Repair } from "./Repair";
import { StopDatabase } from "./StopDatabase";

const ACTIVITY_LOOKS: Record<Activity, { icon: IconName; tone: string }> = {
	running: { icon: "ok", tone: "ok" },
	starting: { icon: "checking", tone: "quiet" },
	stopping: { icon: "checking", tone: "quiet" },
	stopped: { icon: "quiet", tone: "quiet" },
	occupied: { icon: "attention", tone: "attention" },
	silent: { icon: "attention", tone: "attention" },
	unknown: { icon: "unknown", tone: "quiet" },
};

function StateMark({ icon, tone, children }: { icon: IconName; tone: string; children: ReactNode }) {
	return (
		<span className={`state tone-${tone}`}>
			<Icon name={icon} size={20} />
			<span>{children}</span>
		</span>
	);
}

function MessageLine({ message }: { message: Message }) {
	const { t } = useWords();
	const key = `msg.${message.key}`;
	// A core newer than the page: the bare key is better than nothing.
	return <p>{isWordKey(key) ? t(key, message.args) : message.key}</p>;
}

/** Red only for what closes the launch. */
function componentLook({ state, blocksLaunch, optional }: Component): { icon: IconName; tone: string } {
	if (state === "ok") {
		return { icon: "ok", tone: "ok" };
	}
	if (state === "installing") {
		return { icon: "checking", tone: "quiet" };
	}
	if (state === "missing" && optional) {
		return { icon: "quiet", tone: "quiet" };
	}
	return { icon: state, tone: blocksLaunch ? "error" : "attention" };
}

function FixLine({ fix }: { fix: Fix }) {
	const { t } = useWords();
	const words = () => {
		switch (fix.kind) {
			case "wizard":
				return t("diag.fixWizard", { file: WIZARD_FILE, step: t(`step.${fix.step}`) });
			case "file":
				return t("diag.fixFile", { file: fix.file });
			case "localAi":
				return t("diag.fixLocalAi");
			case "repair":
				return t("diag.fixRepair");
			case "client":
				return t("client.diag.card");
			case "setup":
				return t("diag.fixSetup");
		}
	};
	return <p className="fix">{words()}</p>;
}

function ComponentRow({ check, data, component }: { check: Check; data: ProjectState; component: Component }) {
	const { t } = useWords();
	const { id, optional, state, messages, fix } = component;
	// Its button is the way to put it right.
	const entry = id === "client" && state !== "installing" && offersEntry(data) !== null;
	return (
		<li className="component">
			<div className="component-head">
				<h3>{t(`component.${id}`)}</h3>
				{optional && <span className="later">{t("diag.optional")}</span>}
				<StateMark {...componentLook(component)}>{t(`state.${state}`)}</StateMark>
			</div>
			{messages.map((message) => (
				<MessageLine key={message.key} message={message} />
			))}
			{id === "client" && data.client && <Fixes client={data.client} />}
			{entry && <EntryBlock check={check} />}
			{state !== "ok" && state !== "installing" && !entry && <FixLine fix={fix} />}
		</li>
	);
}

interface ServiceRowProps {
	name: string;
	activity: Activity;
	/** Instead of the usual word of the activity. */
	word?: WordKey;
	note: string | null;
	children?: ReactNode;
}

function ServiceRow({ name, activity, word = `activity.${activity}`, note, children }: ServiceRowProps) {
	const { t } = useWords();
	const { icon, tone } = ACTIVITY_LOOKS[activity];
	return (
		<li className="service">
			<div className="component-head">
				<h3>{name}</h3>
				<StateMark icon={icon} tone={tone}>
					{t(word)}
				</StateMark>
			</div>
			{note && <p>{note}</p>}
			{children}
		</li>
	);
}

function LocalDatabaseRow({ check, data, local: { port, occupiedBy } }: { check: Check; data: ProjectState; local: LocalDatabase }) {
	const { t } = useWords();
	const { activity } = data.running.database;
	const word = databaseWord(data);
	const portWord = activity === "occupied" ? "service.occupiedBy" : "service.port";
	const portNote = port === null ? null : t(portWord, { port, name: occupiedBy });
	const note = activity === "unknown" ? t("database.unknown") : word === "database.asleep" ? t("database.withWorld") : null;
	return (
		<ServiceRow
			name={t("database.name")}
			activity={activity}
			word={word}
			note={[portNote, note].filter((part) => part !== null).join(", ") || null}
		>
			<StopDatabase check={check} word="database.stuck" />
		</ServiceRow>
	);
}

function RunningPanel({ check, data }: { check: Check; data: ProjectState }) {
	const { t } = useWords();
	const { running } = data;
	const { local } = running.database;
	const portNote = ({ activity, port, occupiedBy }: PortService) => {
		switch (activity) {
			case "occupied":
				return t("service.occupiedBy", { port, name: occupiedBy });
			case "unknown":
				return t("service.unknownPort", { port });
			default:
				return t("service.port", { port });
		}
	};
	const databaseNote = ({ activity, processes, ports }: DatabaseService) => {
		if (activity === "unknown") {
			return t("service.unknown");
		}
		if (activity !== "running") {
			return null;
		}
		return ports?.length ? t("service.ports", { processes, ports }) : t("service.noPorts", { processes });
	};
	return (
		<section className="panel">
			<h2>{t("diag.running")}</h2>
			<ul>
				{(["database", "loginServer", "gameServer", "chatModel", "memoryModel"] as const).map((id) => {
					if (id === "database" && local) {
						return <LocalDatabaseRow key={id} check={check} data={data} local={local} />;
					}
					// The core calls the model switched off: it looks stopped and says so. The switch of the player is for both of them.
					const off = (id === "chatModel" || id === "memoryModel") && running[id].switchedOff;
					const note = id === "database" ? databaseNote(running[id]) : portNote(running[id]);
					return (
						<ServiceRow
							key={id}
							name={t(`service.${id}`)}
							activity={off ? "stopped" : running[id].activity}
							word={off ? "model.off" : undefined}
							note={off ? t(data.llm?.on === false ? "service.llmOff" : "service.memoryOff") : note}
						/>
					);
				})}
			</ul>
		</section>
	);
}

function ProjectPanel({ data }: { data: ProjectState }) {
	const { lang, t } = useWords();
	const time = new Intl.DateTimeFormat(lang, { dateStyle: "medium", timeStyle: "medium" }).format(data.checkedAt);
	return (
		<section className="panel">
			<h2>{t("diag.project")}</h2>
			<dl>
				<dt>{t("diag.folder")}</dt>
				<dd>{data.root.state === "found" ? <FilePath path={data.root.path} /> : t("world.noRoot")}</dd>
				<dt>{t("diag.projectVersion")}</dt>
				<dd>{data.projectVersion ?? t("diag.unknown")}</dd>
				<dt>{t("diag.launcherVersion")}</dt>
				<dd>{data.version}</dd>
				<dt>{t("diag.checkedAt")}</dt>
				<dd>{time}</dd>
			</dl>
		</section>
	);
}

function Notice({ title, children }: { title: string; children: ReactNode }) {
	return (
		<section className="panel notice">
			<h2 className="tone-error">
				<Icon name="missing" />
				<span>{title}</span>
			</h2>
			{children}
		</section>
	);
}

function MainPanel({ check }: { check: Check }) {
	const { data, failure } = check;
	const { t } = useWords();
	if (failure) {
		return (
			<Notice title={t("diag.errorTitle")}>
				<p>{t(failure.kind === "noCore" ? "diag.noCoreText" : "diag.errorText")}</p>
				{failure.kind === "failed" && (
					<details>
						<summary>{t("diag.errorDetails")}</summary>
						<p className="path">{failure.details}</p>
					</details>
				)}
			</Notice>
		);
	}
	if (!data) {
		return (
			<section className="panel notice">
				<p>{t("home.checking")}</p>
			</section>
		);
	}
	if (data.root.state !== "found") {
		return (
			<Notice title={t("diag.noRootTitle")}>
				{data.root.given && <p>{t("diag.noRootGiven", { folder: data.root.given })}</p>}
				<p>{t("diag.noRootText")}</p>
				<p>{t("diag.noRootFix")}</p>
				<p className="path">{LAUNCHER_COMMAND}</p>
			</Notice>
		);
	}
	return (
		<section className="panel">
			<h2>{t("diag.components")}</h2>
			<ul>
				{data.components.map((component) => (
					<ComponentRow key={component.id} check={check} data={data} component={component} />
				))}
			</ul>
		</section>
	);
}

/** A button with a small second line: what it gives, or why it is closed. */
function NotedButton({ icon, word, note, open, onPress }: NotedButtonProps) {
	return (
		<button type="button" className="again" aria-disabled={!open} onClick={() => open && onPress()}>
			<Icon name={icon} size={20} />
			<span className="noted">
				<span>{word}</span>
				<small>{note}</small>
			</span>
		</button>
	);
}

interface NotedButtonProps {
	icon: IconName;
	word: string;
	note: string;
	open: boolean;
	onPress: () => void;
}

function ReportButtons({ check, report }: Omit<Props, "onWake">) {
	const { t } = useWords();
	const { state, logs } = check.data?.report ?? { state: "unknown" as const, logs: false };
	const note = report.running ? "report.wait" : `report.${state}` as const;
	return (
		<>
			<NotedButton
				icon={report.running ? "checking" : state === "ready" ? "report" : "lock"}
				word={t(report.running ? "report.making" : "report.make")}
				note={t(note)}
				open={state === "ready" && !report.running}
				onPress={report.make}
			/>
			<NotedButton
				icon={logs ? "folder" : "lock"}
				word={t("logs.open")}
				note={t(logs ? "logs.ready" : "logs.none")}
				open={logs && check.busy === null}
				onPress={() => check.perform({ kind: "logs" })}
			/>
		</>
	);
}

/** Why there is no report or no folder; nothing while all is well. */
function HeadFailure({ check: { refused }, report: { failure } }: Omit<Props, "onWake">) {
	const { t } = useWords();
	const words: string[] = [];
	if (failure && failure.kind !== "closed") {
		const word = failure.kind === "timedOut" || failure.kind === "busy" ? `report.${failure.kind}` as const : "report.failed";
		words.push(t(word, { details: failure.details ?? "" }));
	}
	if (refused?.order.kind === "logs") {
		words.push(t("logs.refused", { details: refused.details }));
	}
	return (
		<div role="status" className="head-failure">
			{words.map((word) => (
				<p key={word} className="tone-error">
					{word}
				</p>
			))}
		</div>
	);
}

interface Props {
	check: Check;
	report: BotReport;
	/** The way of the button on Home, and Home itself. */
	onWake: () => void;
}

export function Diagnostics({ check, report, onWake }: Props) {
	const { t } = useWords();
	const { data, checking, again } = check;
	const panels = useRef<HTMLDivElement>(null);
	const job = serverJob(data?.setup);
	const repairs = job !== null && isRepair(job.kind);
	const ended = data?.setup?.last;
	const isEnd = !repairs && ended != null && isRepair(ended.kind);
	const setup = data?.setup;
	// The course of a repair and its end stand above the list, and the button that began it may be far below.
	useEffect(() => {
		if (repairs || isEnd) {
			panels.current?.scrollTo({ top: 0 });
		}
	}, [repairs, isEnd]);
	const repair = data && setup && <Repair check={check} state={data} setup={setup} onWake={onWake} />;
	return (
		// As high as the window, and what does not fit scrolls inside: it asks for no height of the window (App.tsx).
		<section className="section section-fill diagnostics">
			<PageHead title={t("diag.title")} subtitle={t("diag.subtitle")}>
				<div className="head-buttons">
					<ReportButtons check={check} report={report} />
					<button type="button" className="again" aria-disabled={checking} onClick={again}>
						<Icon name={checking ? "checking" : "again"} size={20} />
						<span>{t(checking ? "diag.checking" : "diag.again")}</span>
					</button>
				</div>
			</PageHead>
			<HeadFailure check={check} report={report} />
			<div ref={panels} className="diagnostics-panels tab-panel-scroll" aria-busy={checking}>
				<div className="side-panels main-panels">
					{(repairs || isEnd) && repair}
					<MainPanel check={check} />
					{!repairs && !isEnd && repair}
				</div>
				{data && (
					<div className="side-panels">
						<RunningPanel check={check} data={data} />
						<ProjectPanel data={data} />
					</div>
				)}
			</div>
		</section>
	);
}

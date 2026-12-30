import divider from "../assets/divider.svg";
import { buttonOf, changesMemory, ofJob } from "../button";
import { lackLine, lackOf } from "../client";
import { isWordKey, useWords, type WordKey } from "../i18n";
import { onTheWay } from "../llm";
import { shortageArgs } from "../memory";
import type { Action, Activity, Check, LocalDatabase, ModelService, ProjectState, Verdict } from "../project";
import { helpOf, notReady, offersUpdate, serverJob, wholePercent, worldWord, type News } from "../setup";
import { wakeFailure } from "../windows";
import { ClientFailure, EntryBlock, HomeGame } from "./ClientCard";
import { WIZARD_FILE } from "./files";
import { Icon, type IconName } from "./icons";
import { PopulationBlock } from "./Population";
import { SleepButtons, SleepReason } from "./SleepWorld";
import { StopDatabase } from "./StopDatabase";
import { StopModels } from "./StopModels";
import { HomeLoads } from "./StopLoading";
import { VoiceBlock } from "./VoiceCard";

const REASON_ID = "start-reason";

interface Props {
	check: Check;
	/** What GitHub says of a new version. */
	news: News;
	/** "install" - only opens the page of the work. */
	onStart: (action: Action) => void;
	/** The card of the memory of the server on "Settings". */
	onMemory: () => void;
}

type Tone = Verdict["tone"];

interface Status {
	word: WordKey;
	tone: Tone;
	icon: IconName;
}

const CHECKING: Status = { word: "world.checking", tone: "quiet", icon: "checking" };
const TONE_ICONS: Record<Tone, IconName> = { ok: "ok", quiet: "quiet", attention: "attention", error: "missing" };

function worldStatus({ data, checking }: Check): Status {
	if (checking) {
		return CHECKING;
	}
	if (!data) {
		return { word: "world.error", tone: "error", icon: "missing" };
	}
	const { world, tone } = data.verdict;
	const waits = world === "starting" || world === "stopping" || world === "restarting" || world === "databaseBusy" || serverJob(data.setup) !== null;
	return { word: worldWord(data), tone, icon: waits ? "checking" : TONE_ICONS[tone] };
}

const MODEL_LOOKS: Record<Activity, Pick<Status, "tone" | "icon">> = {
	running: { tone: "ok", icon: "ok" },
	starting: { tone: "quiet", icon: "checking" },
	// Only the game server does it.
	stopping: { tone: "quiet", icon: "checking" },
	stopped: { tone: "quiet", icon: "quiet" },
	occupied: { tone: "attention", icon: "attention" },
	silent: { tone: "attention", icon: "attention" },
	unknown: { tone: "quiet", icon: "unknown" },
};

function modelStatus(model: ModelService | undefined): Status {
	if (!model) {
		return CHECKING;
	}
	const { activity, installed, switchedOff } = model;
	if (switchedOff) {
		return { word: "model.off", tone: "quiet", icon: "quiet" };
	}
	const absent = activity === "stopped" && !installed;
	return { word: absent ? "model.notInstalled" : activity === "stopping" ? "activity.stopping" : `model.${activity}`, ...MODEL_LOOKS[activity] };
}

/** `percent` - of the work on the server that goes on. */
function StatusRow({ icon, name, status, percent }: { icon: IconName; name: string; status: Status; percent?: number }) {
	const { t } = useWords();
	return (
		<>
			<Icon name={icon} size={24} />
			<span className="status-name">{name}</span>
			<span className={`status-state tone-${status.tone}`}>
				<Icon name={status.icon} size={20} />
				<span className="status-word">
					<span>{t(status.word)}</span>
					{/* It changes every second: the page of the work has it for those who listen. */}
					{percent !== undefined && <small aria-hidden="true">{t("home.percent", { percent: wholePercent(percent) })}</small>}
				</span>
			</span>
		</>
	);
}

/**
 * Before the first answer the world and the chat model are already here. The memory model comes with the answer, and only when
 * the core does not call it switched off: it is so by default, so for most players nothing jumps.
 */
function StatusRows({ check }: { check: Check }) {
	const { t } = useWords();
	const { data, failure } = check;
	const models = data ? data.verdict.world !== "noRoot" : !failure;
	const memoryModel = data?.running.memoryModel;
	return (
		<div className="statuses" role="status">
			<StatusRow icon="world" name={t("home.world")} status={worldStatus(check)} percent={serverJob(data?.setup)?.percent} />
			{models && (
				<>
					<StatusRow icon="mind" name={t("service.chatModel")} status={modelStatus(data?.running.chatModel)} />
					{memoryModel && !memoryModel.switchedOff && (
						<StatusRow icon="saves" name={t("service.memoryModel")} status={modelStatus(memoryModel)} />
					)}
				</>
			)}
		</div>
	);
}

/** Why the game cannot be entered: the world does not ask for it, "Play" does. */
function GameLacks({ data }: { data: ProjectState }) {
	const { t } = useWords();
	const lack = lackOf(data);
	const line = lack && lackLine(lack, data.verdict.world === "running", WIZARD_FILE);
	// What the way into the server lacks stands beside its button (EntryBlock).
	return line && lack.kind !== "entry" && <p className={line.tone === "quiet" ? undefined : `tone-${line.tone}`}>{t(line.word, line.args)}</p>;
}

/** What is not set up yet: what the launcher does itself and what is left to the setup wizard. */
function Blocked({ data }: { data: ProjectState }) {
	const { t } = useWords();
	const { installs, closed, wizard } = helpOf(data);
	const names = (ids: Verdict["blocking"]) => ids.map((id) => t(`component.${id}`));
	const itself = installs.length > 0;
	const lack = lackOf(data);
	return (
		<>
			{itself ? <p>{t("home.installs", { list: names(installs) })}</p> : <p>{t("home.blocked", { list: names(notReady(data.verdict)) })}</p>}
			{closed && <p>{t(closed, { file: WIZARD_FILE })}</p>}
			{wizard.length > 0 && (
				<p>{t(itself || closed ? "home.wizardRest" : "home.openWizard", { list: names(wizard), file: WIZARD_FILE })}</p>
			)}
			{lack?.kind === "none" ? <p>{t("client.home.withServer")}</p> : lack && lack.kind !== "wizard" && <GameLacks data={data} />}
		</>
	);
}

interface VerdictProps {
	data: ProjectState;
	database: LocalDatabase | null;
	/** The lines about the sleep of the world say what goes on with it (SleepReason). */
	falls: boolean;
}

/** What the button will do or why it is locked, in the words for the verdict of the core. */
function VerdictReason({ data, database, falls }: VerdictProps) {
	const { t } = useWords();
	const { world, action, blocking, remarks, occupied, missingFiles } = data.verdict;
	const job = serverJob(data.setup);
	// A model that is on its way needs no advice to install it.
	const repairs = onTheWay(data.setup) ? remarks.filter((key) => key !== "llm") : remarks;
	const remarkWords = repairs.map((key) => {
		const word = `remark.${key}`;
		return isWordKey(word) ? t(word) : key;
	});
	const otherRepairs = repairs.length > 0 || blocking.length > 0;
	if (job) {
		return <p>{t(ofJob(job, "home.jobInstall", "home.jobUpdate", "home.jobRepair"))}</p>;
	}
	return (
		<>
			{world === "noRoot" && <p>{t("home.noRoot")}</p>}
			{action === "wake" && <p>{t("home.ready")}</p>}
			{action === "wake" && <GameLacks data={data} />}
			{world === "playable" && repairs.length > 0 && <p>{t("home.remarks", { list: remarkWords.join("; ") })}</p>}
			{world === "starting" && <p>{t("home.starting")}</p>}
			{world === "stopping" && !falls && <p>{t("home.stopping")}</p>}
			{world === "updating" && <p>{t("home.updating")}</p>}
			{world === "halfWorld" && <p>{t("home.halfWorld")}</p>}
			{world === "databaseBusy" && <p>{t("home.databaseBusy")}</p>}
			{world === "databaseLost" && <p className="tone-error">{t("home.databaseLost")}</p>}
			{world === "running" && (action === "play" ? <p>{t("home.running")}</p> : <GameLacks data={data} />)}
			{world === "running" && otherRepairs && <p>{t("home.seeDiagnostics")}</p>}
			{world === "gameStopped" && <p>{t("home.gameStopped")}</p>}
			{world === "loginStopped" && <p>{t("home.loginStopped")}</p>}
			{occupied && (world === "occupied" || world === "loginStopped") && (
				<p>{t("home.occupied", { port: occupied.port, name: occupied.occupiedBy })}</p>
			)}
			{world === "unknown" && <p>{t("home.unknown")}</p>}
			{world === "blocked" && <Blocked data={data} />}
			{world === "noStartFile" && (
				<>
					<p>{t("home.noStartFile", { list: missingFiles })}</p>
					<p>{t("diag.fixWizard", { file: WIZARD_FILE, step: t("step.db") })}</p>
				</>
			)}
			{world === "databaseOccupied" && database && (
				<p>{t("home.databaseOccupied", { port: database.port, name: database.occupiedBy })}</p>
			)}
			{world === "databaseStopped" && <p>{t("home.databaseStopped")}</p>}
			{world === "databaseUnknown" && <p>{t("home.databaseUnknown")}</p>}
		</>
	);
}

/** While a new check runs, the reason of the last answer stays. */
function Reason({ check }: { check: Check }) {
	const { t } = useWords();
	const { data, failure, refused, busy } = check;
	if (data) {
		const starts = refused?.order.kind === "wake" || refused?.order.kind === "play";
		const failed = serverJob(data.setup) ? null : wakeFailure(data.startTrouble, data.verdict.wakeFailed);
		return (
			<>
				{starts && <p className="tone-error">{t("home.startError", { details: refused.details })}</p>}
				{failed && <p className="tone-attention">{t(failed.word, failed.args)}</p>}
				{changesMemory(busy) && <p className="tone-attention">{t("home.memoryChanges")}</p>}
				{busy === "useOwnClient" && <p className="tone-attention">{t("client.own.goes")}</p>}
				{busy === "stopDatabase" && <p className="tone-attention">{t("home.databaseStops")}</p>}
				<SleepReason check={check} />
				<VerdictReason data={data} database={data.running.database.local} falls={(data.sleep?.stage ?? "idle") !== "idle"} />
				{data.memory?.short && <p className="tone-attention">{t("home.shortage", shortageArgs(data.memory))}</p>}
			</>
		);
	}
	if (!failure) {
		return <p>{t("home.checking")}</p>;
	}
	return <p>{t(failure.kind === "noCore" ? "diag.noCoreText" : "home.error")}</p>;
}

/** A new version is out: the way to the page "Setup". */
function UpdateNews({ check: { data }, news, onStart }: Omit<Props, "onMemory">) {
	const { t } = useWords();
	if (!data || !offersUpdate(data.setup, news)) {
		return null;
	}
	return (
		<div className="home-update">
			<p>{t("home.updateNews")}</p>
			<button type="button" className="secondary action" onClick={() => onStart("install")}>
				<span>{t("home.updateGo")}</span>
			</button>
		</div>
	);
}

function StartButton({ check: { data, busy }, onStart }: Pick<Props, "check" | "onStart">) {
	const { t } = useWords();
	const { word, mark, action } = buttonOf(data?.verdict, busy, serverJob(data?.setup));
	// Not `disabled`: the button would lose the focus of the keyboard at the very press.
	return (
		<button
			type="button"
			className="primary start"
			aria-disabled={action === null}
			aria-describedby={REASON_ID}
			onClick={() => action && onStart(action)}
		>
			{mark !== "none" && <Icon name={mark === "wait" ? "checking" : "lock"} />}
			<span>{t(word)}</span>
		</button>
	);
}

export function Home({ check, news, onStart, onMemory }: Props) {
	const { t } = useWords();
	const { data } = check;
	const { setup, client } = data ?? {};
	// A world at work without the game: the two ways to get it stand in the place of a "Play" that cannot be pressed.
	const gets = data?.verdict.world === "running" && setup && client && lackOf(data)?.kind === "none";
	return (
		<section className="home">
			<div className="home-block">
				<h1>{t("home.title")}</h1>
				<p className="home-subtitle">{t("home.subtitle")}</p>
				<img className="divider" src={divider} alt="" width={400} height={20} draggable={false} />
				<StatusRows check={check} />
				{gets ? <HomeGame check={check} setup={setup} client={client} describedBy={REASON_ID} /> : <StartButton check={check} onStart={onStart} />}
				<EntryBlock check={check} />
				<ClientFailure check={check} />
				<SleepButtons check={check} />
				<VoiceBlock check={check} />
				<PopulationBlock check={check} onMemory={onMemory} />
				<div className="reason" id={REASON_ID}>
					<Reason check={check} />
				</div>
				<HomeLoads check={check} />
				<UpdateNews check={check} news={news} onStart={onStart} />
				<StopModels check={check} />
				<StopDatabase check={check} word="home.databaseStuck" />
			</div>
		</section>
	);
}

// The news from GitHub: the hook that asks for them, the cards "Version" and "A new launcher is needed" of the page "Setup" and the card
// "Updates" of the settings.
import { useCallback, useEffect, useId, useRef, useState } from "react";
import { useWords, type WordKey } from "../i18n";
import { maySwitch, offersSwitch, switchLeft } from "../channelSwitch";
import { launcherWord, likelyChannel } from "../launcherRelease";
import type { Check, Core, ProjectState, Setup, UpdateAnswer } from "../project";
import {
	channelWord,
	checksProject,
	checksUpdates,
	dueCheck,
	lastTried,
	mayUpdate,
	newsOf,
	saveAnswer,
	saveChecksUpdates,
	saveTried,
	storedAnswer,
	toStore,
	updateClosed,
	updatedBy,
	updateWord,
	wasTried,
	ZIP_CHANNELS,
	type Channel,
	type News,
	type StoredVersions,
} from "../setup";
import { WIZARD_FILE } from "./files";
import { Icon } from "./icons";
import type { LauncherUpdates } from "./NewLauncher";

const FAILURES = ["noAnswer", "noGit", "noCurl", "refused", "closed"] as const satisfies UpdateAnswer["kind"][];

export interface CheckFailure {
	kind: (typeof FAILURES)[number] | "error";
	details: string | null;
}

/** Of an answer without news. */
export function failureOf({ kind, details }: UpdateAnswer): CheckFailure {
	return { kind: FAILURES.find((one) => one === kind) ?? "error", details };
}

export interface Updates {
	/** Whether the launcher asks GitHub at its start. */
	enabled: boolean;
	setEnabled: (enabled: boolean) => void;
	checking: boolean;
	news: News;
	/** Where the archive of the project came from, as the player has said; null - he has not. */
	picked: Channel | null;
	pick: (channel: Channel) => void;
	/** The numbers of the channels, for a folder from an archive. */
	versions: StoredVersions | null;
	/** The last check said nothing; what was known before it stays. */
	failure: CheckFailure | null;
	check: () => void;
	/** Past what is kept: only the window with the choice asks for them. */
	checkChannels: Core["checkChannels"];
	/** The channel the folder was told to go to and is not on yet; null - there is none. This run of the launcher only. */
	switching: Channel | null;
	/** null - an ordinary update is begun. */
	switchTo: (channel: Channel | null) => void;
}

/** Past `perform`: GitHub may be slow, and the buttons of the world work meanwhile. */
export function useUpdates({ checkUpdate, checkChannels }: Core, data: ProjectState | null): Updates {
	const [enabled, setEnabled] = useState(checksUpdates);
	const [stored, setStored] = useState(storedAnswer);
	const [picked, setPicked] = useState<Channel | null>(null);
	const [to, switchTo] = useState<Channel | null>(null);
	const [checking, setChecking] = useState(false);
	const [failure, setFailure] = useState<Updates["failure"]>(null);
	/** Two quick clicks come before the page is drawn again. */
	const pressed = useRef(false);
	/** Once, by the first answer of the core. */
	const looked = useRef(false);
	const folder = data?.setup?.folder ?? null;
	const archive = folder?.kind === "zip";

	const check = useCallback(async () => {
		if (pressed.current) {
			return;
		}
		pressed.current = true;
		setChecking(true);
		setFailure(null);
		try {
			const answer = await checkUpdate();
			const now = Date.now();
			if (wasTried(answer.kind)) {
				saveTried(archive, now);
			}
			const next = toStore(answer, now);
			if (next) {
				saveAnswer(next);
				setStored(next);
			} else {
				setFailure(failureOf(answer));
			}
		} catch (error) {
			setFailure({ kind: "error", details: String(error) });
		}
		setChecking(false);
		pressed.current = false;
	}, [checkUpdate, archive]);

	useEffect(() => {
		if (data === null || looked.current) {
			return;
		}
		looked.current = true;
		if (dueCheck(enabled, folder, lastTried(archive), Date.now())) {
			void check();
		}
	}, [data, enabled, folder, archive, check]);

	const choose = useCallback((next: boolean) => {
		saveChecksUpdates(next);
		setEnabled(next);
	}, []);

	const news = newsOf(folder, stored, data && { own: data.projectVersion, channel: picked ?? likelyChannel(data.version) });
	const versions = archive && stored?.kind === "versions" ? stored : null;
	return { enabled, setEnabled: choose, checking, news, picked, pick: setPicked, versions, failure, check, checkChannels, switching: switchLeft(folder, to), switchTo };
}

interface AnswerProps {
	checking: boolean;
	/** The words of the answer that is known; null - the failure says it all. */
	word: string | null;
	tone: "tone-attention" | "tone-ok" | undefined;
	/** When it was given. */
	at: number | null;
	failure: { word: string; details: string | null } | null;
}

/** What GitHub said, of the project or of the launcher. */
function AnswerLines({ checking, word, tone, at, failure }: AnswerProps) {
	const { lang, t } = useWords();
	return (
		<div role="status" className="setup-lines">
			{checking ? (
				<p className="line">
					<Icon name="checking" size={20} />
					<span>{t("setup.news.checking")}</span>
				</p>
			) : (
				word && (
					<p className="setup-news">
						<span className={tone}>{word}</span>
						{at !== null && (
							<span className="tone-quiet">
								{t("setup.news.at", { time: new Intl.DateTimeFormat(lang, { dateStyle: "medium", timeStyle: "short" }).format(at) })}
							</span>
						)}
					</p>
				)
			)}
			{failure && !checking && (
				<div className="step-failure">
					<p className="tone-attention">{failure.word}</p>
					{failure.details && (
						<details>
							<summary>{t("diag.errorDetails")}</summary>
							<p className="path">{failure.details}</p>
						</details>
					)}
				</div>
			)}
		</div>
	);
}

function newsWord(news: News, half: boolean, picked: Channel | null): WordKey {
	if (half) {
		return "setup.news.latestBroken";
	}
	if ("version" in news) {
		return news.kind === "newer" ? "setup.news.newerVersion" : picked ? "setup.news.older" : "setup.news.olderUnpicked";
	}
	return news.kind === "newer" && news.count !== null ? "setup.news.newerCount" : `setup.news.${news.kind}`;
}

function NewsLines({ state, updates: { checking, news, picked, failure }, unfinished }: { state: ProjectState; updates: Updates; unfinished: boolean }) {
	const { t } = useWords();
	// "This is the latest version" next to "the last update broke off" would contradict it.
	const half = unfinished && (news.kind === "latest" || news.kind === "older");
	const values = {
		count: "count" in news ? news.count : null,
		file: WIZARD_FILE,
		version: "version" in news ? news.version : null,
		own: "own" in news ? news.own : null,
		channel: t(channelWord(picked ?? likelyChannel(state.version))),
	};
	return (
		<AnswerLines
			checking={checking}
			word={t(newsWord(news, half, picked), values)}
			tone={news.kind === "newer" ? "tone-attention" : news.kind === "latest" && !half ? "tone-ok" : undefined}
			at={"at" in news ? news.at : null}
			failure={failure && { word: t(`setup.checkFailed.${failure.kind}`), details: failure.details }}
		/>
	);
}

function ChannelChoice({ updates: { picked, pick, versions }, closed }: { updates: Updates; closed: boolean }) {
	const { t } = useWords();
	const id = useId();
	return (
		<>
			<p id={`${id}-question`}>{t("setup.zip.question")}</p>
			<div className="choices choices-two" role="radiogroup" aria-labelledby={`${id}-question`}>
				{ZIP_CHANNELS.map((channel) => (
					<label key={channel} className={`choice ${closed ? "choice-closed" : ""}`}>
						{/* Not `disabled`: it would lose the focus of the keyboard. */}
						<input type="radio" name={id} checked={channel === picked} aria-disabled={closed} onChange={() => closed || pick(channel)} />
						<span className="choice-size">{t(channelWord(channel))}</span>
						{versions?.[channel] && <span className="choice-bots">{versions[channel]}</span>}
					</label>
				))}
			</div>
			<p className="tone-quiet">{t("setup.zip.about")}</p>
		</>
	);
}

interface VersionProps {
	check: Check;
	state: ProjectState;
	setup: Setup;
	updates: Updates;
	/** Its button is the main one of the page. */
	main: boolean;
	onUpdate: () => void;
	onSwitch: () => void;
}

export function VersionCard({ check: { busy }, state, setup, updates, main, onUpdate, onSwitch }: VersionProps) {
	const { t } = useWords();
	const id = useId();
	const { folder, unfinished } = setup;
	const closed = updateClosed(setup);
	const by = updatedBy(folder);
	const open = mayUpdate(setup, busy, updates.news, updates.picked);
	const switches = maySwitch(setup, busy);
	const begins = busy === "update" || busy === "switch";
	const version = t("setup.version.now", { version: state.projectVersion ?? t("diag.unknown") });
	return (
		<section className="panel card">
			<h2>
				<Icon name="again" size={28} />
				<span>{t("setup.version.title")}</span>
			</h2>
			<p className="memory-now">
				{folder.kind === "git" && <strong>{t(channelWord(folder.branch), { name: folder.branch })}</strong>}
				<span>{version}</span>
			</p>
			{by === "wizard" && <p>{t("setup.wizardOnly", { file: WIZARD_FILE })}</p>}
			{by !== "wizard" && <NewsLines state={state} updates={updates} unfinished={unfinished} />}
			{by === "pick" && <ChannelChoice updates={updates} closed={setup.closed !== null || busy !== null} />}
			{by !== "wizard" && (
				<>
					{unfinished && (
						<p className="line tone-attention">
							<Icon name="attention" size={20} />
							<span>{t("setup.broken")}</span>
						</p>
					)}
					<div className="actions actions-wrap">
						<button
							type="button"
							className={`${main ? "primary" : "secondary"} action`}
							aria-disabled={!open}
							aria-describedby={closed ? `${id}-note` : undefined}
							onClick={() => open && onUpdate()}
						>
							{(begins || closed) && <Icon name={begins ? "checking" : "lock"} size={20} />}
							<span>{t(begins ? "setup.begins" : updateWord(setup))}</span>
						</button>
						<button type="button" className="secondary action" aria-disabled={updates.checking} onClick={updates.check}>
							<span>{t("setup.check")}</span>
						</button>
						{offersSwitch(setup) && (
							<button type="button" className="secondary action" aria-disabled={!switches} aria-describedby={closed ? `${id}-note` : undefined} onClick={() => switches && onSwitch()}>
								{closed && <Icon name="lock" size={20} />}
								<span>{t("setup.switch")}</span>
							</button>
						)}
						{closed && (
							<p id={`${id}-note`} className="action-note">
								{t(closed)}
							</p>
						)}
					</div>
				</>
			)}
		</section>
	);
}

/** What GitHub said of the launcher itself; `needed` - the project does not work with this one, and "it is the latest" is no good news. */
function LauncherLines({ launcher: { checking, news, failure, openFailed }, needed = false }: { launcher: LauncherUpdates; needed?: boolean }) {
	const { t } = useWords();
	const none = needed && news.kind === "latest";
	return (
		<>
			<AnswerLines
				checking={checking}
				word={news.kind === "unknown" && failure ? null : t(none ? "launcher.old.none" : launcherWord(news), { version: news.kind === "newer" ? news.version : null })}
				tone={news.kind === "newer" || none ? "tone-attention" : news.kind === "latest" ? "tone-ok" : undefined}
				at={"at" in news ? news.at : null}
				failure={failure && { word: t(`launcher.checkFailed.${failure.kind}`), details: failure.details }}
			/>
			{openFailed && (
				<p className="tone-attention" role="alert">
					{t("launcher.openFailed")}
				</p>
			)}
		</>
	);
}

/** The project does not work with this launcher: the way to a newer one, on the page where the work is closed. */
export function OldLauncherCard({ own, launcher }: { own: string; launcher: LauncherUpdates }) {
	const { t } = useWords();
	const { news, checking, check, open } = launcher;
	const newer = news.kind === "newer";
	return (
		<section className="panel card">
			<h2>
				<Icon name="again" size={28} />
				<span>{t("launcher.old.title")}</span>
			</h2>
			<p>{t("launcher.old.about", { version: own })}</p>
			<LauncherLines launcher={launcher} needed />
			{newer && (
				<>
					<p>{t("launcher.new.download")}</p>
					<p>{t("launcher.new.install")}</p>
				</>
			)}
			<div className="actions">
				<button type="button" className="primary action" aria-disabled={!newer && checking} onClick={() => (newer ? void open(news.version) : checking || check())}>
					<span>{t(newer ? "launcher.open" : "setup.check")}</span>
				</button>
			</div>
		</section>
	);
}

/** "Settings", the tab "Launcher": both the project and the launcher itself. A version the player has skipped is named here too. */
export function UpdatesCard({ state, updates, launcher }: { state: ProjectState; updates: Updates; launcher: LauncherUpdates }) {
	const { t } = useWords();
	const id = useId();
	const { enabled, setEnabled } = updates;
	const { news } = launcher;
	const { setup } = state;
	const ofProject = checksProject(setup?.folder ?? null);
	const checking = launcher.checking || updates.checking;
	const check = () => {
		launcher.check();
		if (ofProject) {
			updates.check();
		}
	};
	return (
		<section className="panel card">
			<h2>
				<Icon name="again" size={28} />
				<span>{t("updates.title")}</span>
			</h2>
			{setup && (
				<div className="updates-row">
					<h3>{t("updates.project", { version: state.projectVersion ?? t("diag.unknown") })}</h3>
					{ofProject ? <NewsLines state={state} updates={updates} unfinished={setup.unfinished} /> : <p className="tone-quiet">{t("updates.notAsked")}</p>}
				</div>
			)}
			<div className="updates-row">
				<h3>{t("updates.launcher", { version: state.version })}</h3>
				{news.kind === "newer" && (
					<button type="button" className="secondary action" onClick={() => void launcher.open(news.version)}>
						<span>{t("launcher.open")}</span>
					</button>
				)}
				<LauncherLines launcher={launcher} />
			</div>
			<div className="actions">
				<button type="button" className="secondary action" aria-disabled={checking} onClick={() => checking || check()}>
					<span>{t("setup.check")}</span>
				</button>
			</div>
			<div className="actions">
				<button
					type="button"
					role="switch"
					className="setting-switch updates-switch"
					aria-checked={enabled}
					aria-describedby={`${id}-note`}
					onClick={() => setEnabled(!enabled)}
				>
					<span className="setting-knob" aria-hidden="true" />
					<span>{t("updates.switch")}</span>
				</button>
				<p id={`${id}-note`} className="action-note">
					{t(enabled ? "updates.on" : "updates.off")}
				</p>
			</div>
		</section>
	);
}

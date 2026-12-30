// Setting up the server and updating the project in words and buttons: the course of the work, how it ended, the news from GitHub.
// What is true is decided by the core (src-tauri\src\setup*.rs). No DOM and no React here: tests\setup.test.ts runs it.
import { asideLeft, asideNow, elsewhere, endedAside, isAside, maybeAwake, named, which, type Which } from "./aside";
import { asideEnd, byWhich } from "./asideEnd";
import { lackOf, serverReason } from "./client";
import type { WordKey } from "./i18n";
import { notPlaced, type Waves } from "./population";
import type { Busy, ComponentId, Folder, InstallPlan, Job, JobEnd, JobKind, Order, ProjectState, RepairKind, Setup, StageId, UpdateAnswer, Verdict } from "./project";
import { compareProjects, isProjectVersion } from "./projectVersion";
import { closingRepair, isRepair, offersRepair, repairClosed, repairEnd } from "./repair";
import type { Line } from "./sleep";

/** 1:05, 12:40, 1:02:05. */
export function clock(seconds: number): string {
	const whole = Math.max(0, Math.floor(seconds));
	const two = (part: number) => String(part).padStart(2, "0");
	const hours = Math.floor(whole / 3600);
	const minutes = Math.floor(whole / 60) % 60;
	return hours > 0 ? `${hours}:${two(minutes)}:${two(whole % 60)}` : `${minutes}:${two(whole % 60)}`;
}

const MB = 2 ** 20;

/** As the browsers and Windows count them. */
export function megabytes(bytes: number): number {
	return Math.round(bytes / MB);
}

/** Up: "about 10 minutes" for nine and a bit. */
export function wholeMinutes(seconds: number): number {
	return Math.max(1, Math.ceil(seconds / 60));
}

/** Down, so that 100 is said only of what is over. */
export function wholePercent(percent: number): number {
	return Math.min(100, Math.max(0, Math.floor(percent)));
}

/** The work that changes the server. While only something beside the world is being set up there is none: the world lives on beside that. */
export function serverJob(setup: Pick<Setup, "job"> | null | undefined): Job | null {
	return setup?.job && !setup.job.background ? setup.job : null;
}

/** The works of the page "Setup"; those of "Repair" are begun on the page "Diagnostics" (repair.ts), and their course and end are said here too. */
export type SetupKind = Exclude<JobKind, RepairKind>;

/** The state of the world in a word or two. A step that is not of this launcher may be one of an installation as well as of an update. */
export function worldWord({ verdict: { world }, setup }: Pick<ProjectState, "verdict" | "setup">): WordKey {
	return world === "updating" && !serverJob(setup) ? "world.step" : `world.${world}`;
}

/** Only the module of the bots is built anew: the server itself is in place. */
export function isRebuild(stages: readonly StageId[]): boolean {
	const own = stages.filter((id) => id !== "asleep" && !isAside(id));
	return own.length === 1 && own[0] === "bots";
}

/** What goes on, in the title of the card. */
export function jobTitle(job: Pick<Job, "kind" | "stages" | "background" | "asidePercent">): WordKey {
	const { kind, stages, background } = job;
	if (isRepair(kind)) {
		return `repair.job.${kind}`;
	}
	return background ? `setup.job.${asideNow({ job: job as Job })?.stage ?? "llm"}` : kind === "update" ? "setup.job.update" : isRebuild(stages.map(({ id }) => id)) ? "setup.job.rebuild" : "setup.job.install";
}

export interface Loaded {
	word: "setup.loadedOf" | "setup.loaded";
	args: { done: number; total?: number };
}

/** How much of the file is here; null - nothing is downloaded, or it is not known yet. */
export function loadedOf({ bytes, total }: Pick<Job["now"], "bytes" | "total">): Loaded | null {
	if (bytes === null) {
		return null;
	}
	const done = megabytes(bytes);
	return total === null ? { word: "setup.loaded", args: { done } } : { word: "setup.loadedOf", args: { done, total: megabytes(total) } };
}

export interface End {
	title: WordKey;
	/** Of the title; quiet - the player has stopped it himself. */
	tone: "ok" | "quiet" | "attention" | "error";
	/** The places {stage}, {version} and {file} are filled by the page. */
	lines: Line[];
	stage: StageId | null;
	/** The words of the step or of Windows as they are. */
	details: string | null;
	/** The same can be asked for once more. */
	retry: boolean;
	/** What else did not come beside it. */
	also?: { stage: StageId; lines: Line[]; details: string | null }[];
}

export type Seen = Pick<ProjectState, "verdict" | "setup" | "llm"> & { client?: ProjectState["client"] };

/** What the game itself lacks yet. Its way into the world has a button on Home; what comes by itself needs no words here. */
export function clientLeft({ verdict, setup, client = null }: Seen): Line[] {
	const lack = lackOf({ verdict, setup, client });
	switch (lack?.kind) {
		case undefined:
		case "loads":
		case "works":
			return [];
		case "wizard":
			return [{ word: "setup.left.client", tone: "attention" }];
		case "lost":
			return [{ word: "msg.client.lost", args: { path: lack.path }, tone: "attention" }];
		case "entry":
			return [{ word: "setup.left.entry", tone: "attention" }];
		case "none":
			return [{ word: "setup.left.game", tone: "attention" }];
	}
}

/** A model that has come into its place: when it begins to work. */
function llmDone({ llm, verdict }: Seen): Line {
	return { word: llm?.on === false ? "setup.left.llmOff" : maybeAwake(verdict) ? "setup.done.llmNext" : "llm.wakes", tone: "quiet" };
}

/** The launcher was closed, and the work did not come to its end without it. */
function interrupted(last: JobEnd, { setup }: Seen): End {
	const rest = { tone: "attention", stage: null, details: null, retry: offersRepeat(last, setup) } as const;
	if (last.kind !== "update") {
		return { ...rest, title: "setup.interrupted.install", lines: [{ word: "setup.interrupted.goesOn", tone: "attention" }] };
	}
	// An update is one step: it goes from its beginning, and what is done already it finds itself.
	const files: Line[] = setup?.unfinished ? [{ word: "setup.interrupted.filesFirst", tone: "quiet" }] : [];
	return { ...rest, title: "setup.interrupted.update", lines: [{ word: "setup.interrupted.again", tone: "attention" }, ...files] };
}

/** Whether the same can be asked for once more: there is what to do, and what stood in the way may have gone. */
export function offersRepeat(last: JobEnd, setup: Setup | null): boolean {
	const { kind, result } = last;
	if (result.kind === "done") {
		return false;
	}
	if (endedAside(last, setup)) {
		return named(asideLeft(last, setup)).length > 0;
	}
	if (isRepair(kind)) {
		return setup !== null && offersRepair(last, setup);
	}
	if (kind === "install") {
		// The card "Server" says why the plan cannot be done here.
		return setup !== null && setup.install.stages.length > 0 && setup.install.closed === null;
	}
	// Until the channel has another version, or this launcher is another one, the answer will be the same.
	return !(result.kind === "notFit" && result.why !== "unknown");
}

/** The last work of this page: how a repair ended is said by "Diagnostics". */
export function lastSetup({ last }: Pick<Setup, "last">): JobEnd | null {
	return last && !isRepair(last.kind) ? last : null;
}

/** The project in the folder, or the version the last update was begun for, asks for a newer launcher: the page tells the way to it. */
export function needsNewLauncher(setup: Setup): boolean {
	const result = lastSetup(setup)?.result;
	return setup.closed === "oldLauncher" || (result?.kind === "notFit" && result.why === "oldLauncher");
}

/** Whose button is the main one of the page: of the end of the last work, of the server, of the game or of the version. One at a time; null
 * is also when that of the new launcher is. */
export function mainButton(setup: Setup, news: News): "end" | "server" | "client" | "version" | null {
	const { install, folder, unfinished } = setup;
	if (needsNewLauncher(setup)) {
		return null;
	}
	const last = lastSetup(setup);
	const by = updatedBy(folder);
	const repeats = last !== null && offersRepeat(last, setup) ? repeatOf(last, setup) : null;
	// Files of two versions: whatever else there is to do waits for the update.
	if (unfinished && by !== "wizard") {
		return repeats === "update" ? "end" : "version";
	}
	if (repeats) {
		return "end";
	}
	if (install.stages.length > 0) {
		return "server";
	}
	if (install.client) {
		return "client";
	}
	const calls = by === "pick" ? news.kind !== "older" : news.kind === "newer";
	return calls && (last === null || last.result.kind === "done") ? "version" : null;
}

/** An update that broke off goes on, whoever has begun it. */
export function updateWord({ unfinished }: Setup): "setup.continue" | "setup.update" {
	return unfinished ? "setup.continue" : "setup.update";
}

export function repeatWord(last: JobEnd, setup: Setup): "setup.continue" | "setup.continueLoad" | "setup.repeat" {
	const { unfinished, repair } = setup;
	if (last.result.kind === "stopped") {
		return "setup.continueLoad";
	}
	return last.result.kind === "broken" || (unfinished && repeatOf(last, setup) === "update") || repair.pending === last.kind ? "setup.continue" : "setup.repeat";
}

/** What "Repeat" and "Continue" begin: when only something beside the server did not come, the server is in place already. The first of what
 * is left brings the others after it (orderOf). */
export function repeatOf(last: JobEnd, setup: Setup | null): JobKind {
	if (!endedAside(last, setup)) {
		return last.kind;
	}
	const { result } = last;
	return named(asideLeft(last, setup))[0] ?? ("stage" in result && isAside(result.stage) ? result.stage : "llm");
}

/** Why it cannot be begun now, for the player to do something about it. */
export function repeatClosed(last: JobEnd, setup: Setup, picked: Channel | null, news: News = { kind: "unknown" }): WordKey | null {
	const kind = repeatOf(last, setup);
	if (isRepair(kind)) {
		return repairClosed(setup);
	}
	// The channel of an archive is known only to the launcher that was closed.
	const asks = kind === "update" && updatedBy(setup.folder) === "pick" && picked === null;
	const back = kind === "update" && !setup.unfinished && news.kind === "older";
	return closedFor(kind, setup) ?? (asks ? "setup.repeat.pick" : back ? "setup.repeat.older" : null);
}

/** How the last work ended: of this run of the launcher, or of the one before that was closed in the middle of it. `copy` - the date and
 * the size of the world that is set aside, for a repair. */
export function endOf(last: JobEnd, state: Seen, copy: string | null = null): End {
	const { kind, result, stages } = last;
	const install = kind === "install";
	if (isRepair(kind)) {
		return repairEnd(kind, last, state, copy);
	}
	if (result.kind === "stopped" || endedAside(last, state.setup)) {
		return asideEnd(last, state, offersRepeat(last, state.setup), clientLeft(state));
	}
	if (result.kind === "broken") {
		return interrupted(last, state);
	}
	if (result.kind === "done") {
		const came = which((one) => stages.some(({ id }) => id === one));
		const voice: Line[] = came.voice ? [{ word: maybeAwake(state.verdict) ? "setup.done.voiceNext" : "setup.done.voiceWakes", tone: "quiet" }] : [];
		if (kind === "llm" || kind === "client" || kind === "voice") {
			const title = byWhich(came, { llm: "setup.done.llm", client: "setup.done.client", voice: "setup.done.voice", both: "setup.done.both", more: "setup.done.more" } as const);
			const lines = [...(came.client ? clientLeft(state) : []), ...(came.llm ? [llmDone(state)] : []), ...voice];
			return { title, tone: "ok", lines, stage: null, details: null, retry: false };
		}
		const bots = last.also.filter(({ stage }) => stage === "population").map(notPlaced);
		const also = bots.length > 0 && { also: bots };
		// All that the launcher can do here is done, and without the database there is no server yet.
		if (install && serverBeyondPlan(state).includes("database")) {
			return { title: "setup.unfinished.install", tone: "attention", lines: [{ word: "setup.failed.wizardDatabase", tone: "attention" }], stage: null, details: null, retry: false, ...also };
		}
		const title = install ? (isRebuild(stages.map(({ id }) => id)) ? "setup.done.rebuild" : "setup.done.install") : result.changed ? "setup.done.update" : "setup.done.same";
		const lines: Line[] = install ? clientLeft(state) : [{ word: "setup.done.version", tone: "quiet" }];
		if (install && came.llm) {
			lines.push(llmDone(state));
		} else if (install && elsewhere(state.setup) !== "llm") {
			const word = state.verdict.remarks.includes("llm") ? "setup.left.llm" : state.verdict.remarks.includes("llmWizard") ? "setup.left.llmWizard" : null;
			lines.push(...(word ? [{ word, tone: "quiet" } as const] : []));
		}
		lines.push(...(install ? voice : []));
		return { title, tone: "ok", lines, stage: null, details: null, retry: false, ...also };
	}
	const retry = offersRepeat(last, state.setup);
	const title = install ? "setup.unfinished.install" : "setup.unfinished.update";
	if (result.kind !== "failed") {
		return {
			title: install ? "setup.notBegun.install" : "setup.notBegun.update",
			tone: "attention",
			lines: [{ word: result.kind === "notFit" ? `setup.notFit.${result.why}` : `setup.notAsleep.${result.why}`, tone: "attention" }],
			stage: null,
			details: null,
			retry,
		};
	}
	const { failure, stage } = result;
	const lines: Line[] = [{ word: "setup.failed.stage", tone: "error" }];
	if (failure.kind === "noStep") {
		lines.push({ word: "setup.installClosed.noStep", tone: "attention" });
	} else if (failure.kind !== "failed") {
		lines.push({ word: `setup.failed.${failure.kind}`, tone: "attention" });
	} else {
		const reason = serverReason(failure.details, stage);
		lines.push(...(reason ? [{ word: reason, tone: "attention" } as const] : []));
	}
	if (!install) {
		// By the stage of the bots the files are new already, and nobody puts the old ones back.
		lines.push({ word: stage === "bots" ? "setup.failed.botsLeft" : "setup.failed.back", tone: "quiet" }, { word: "setup.failed.wizardBack", tone: "quiet" });
	} else if (retry) {
		lines.push({ word: "setup.failed.goesOn", tone: "quiet" });
	}
	return { title, tone: "error", lines, stage, details: failure.details, retry };
}

/** The parts of the server as the other pages call them: the database is made in two stages. */
export function partsOf(stages: readonly StageId[]): ("core" | "database" | "bots" | "geodata")[] {
	const parts = { core: ["core"], database: ["database", "schema"], bots: ["bots"], geodata: ["geodata", "geodataGet"] } as const satisfies Record<string, readonly StageId[]>;
	return (["core", "database", "bots", "geodata"] as const).filter((part) => parts[part].some((id) => stages.includes(id)));
}

/** Why "Install" is closed; null - it is not. What will not pass by itself goes first: to stop the world for it would be in vain. */
export function installClosed({ closed, install }: Setup): WordKey | null {
	return install.closed ? `setup.installClosed.${install.closed}` : closed && `setup.closed.${closed}`;
}

export interface Help {
	/** The launcher sets these up itself. */
	installs: ComponentId[];
	/** It would, but not now: why. */
	closed: WordKey | null;
	/** These are for the wizard. */
	wizard: ComponentId[];
}

/** What is not ready for playing: what closes the start of the world and, the last, the game itself (the client), which does not. */
export function notReady({ blocking, clientReady }: Pick<Verdict, "blocking" | "clientReady">): ComponentId[] {
	return clientReady ? blocking : [...blocking, "client"];
}

/** Those of them that are not in the plan of the launcher. */
function beyondPlan(ids: readonly ComponentId[], setup: Setup | null): ComponentId[] {
	const parts: ComponentId[] = partsOf(setup?.install.stages ?? []);
	return ids.filter((id) => !parts.includes(id));
}

/** What closes the start of the world and is not in the plan: parts of the server, the client has words of its own. */
export function serverBeyondPlan({ verdict, setup }: Pick<ProjectState, "verdict" | "setup">): ComponentId[] {
	return beyondPlan(verdict.blocking, setup);
}

/** What to do about a world that is not set up to the end (Home). The game the launcher can get itself has words of its own (client.ts). */
export function helpOf({ verdict, setup, client = null }: Pick<ProjectState, "verdict" | "setup"> & { client?: ProjectState["client"] }): Help {
	const wizards = lackOf({ verdict, setup, client })?.kind === "wizard";
	const all = notReady({ ...verdict, clientReady: !wizards });
	const others = beyondPlan(all, setup);
	if (verdict.action === "install") {
		return { installs: partsOf(setup?.install.stages ?? []), closed: null, wizard: others };
	}
	const closed = setup && installClosed(setup);
	return closed && others.length < all.length ? { installs: [], closed, wizard: others } : { installs: [], closed: null, wizard: all };
}

/** What to do with the geodata by hand; null - it is in place, or the launcher puts it there itself. */
export function geodataHint({ geodata }: InstallPlan): "setup.geodata.none" | "setup.geodata.packed" | "setup.geodata.l2d" | null {
	return geodata === null || geodata === "zip" || geodata === "download" ? null : `setup.geodata.${geodata}`;
}

export type Channel = "main" | "stage";
/** An archive says nothing of the channel it came from. */
export const ZIP_CHANNELS: readonly Channel[] = ["main", "stage"];

const CHANNELS: Record<string, "setup.channel.main" | "setup.channel.stage" | "setup.channel.dev" | undefined> = {
	main: "setup.channel.main",
	stage: "setup.channel.stage",
	dev: "setup.channel.dev",
};

export function channelWord(branch: string): "setup.channel.main" | "setup.channel.stage" | "setup.channel.dev" | "setup.channel.other" {
	return (Object.hasOwn(CHANNELS, branch) && CHANNELS[branch]) || "setup.channel.other";
}

/** Who updates this folder: the launcher from its channel, the launcher from the channel picked by the player, or only the wizard. */
export function updatedBy(folder: Folder): "channel" | "pick" | "wizard" {
	return folder.kind === "zip" ? "pick" : folder.kind === "git" && folder.channel ? "channel" : "wizard";
}

/** The last answer of GitHub, kept between the runs of the launcher: of a folder on a channel, or of one from an archive. */
export type Stored = StoredCommit | StoredVersions;

export interface StoredCommit {
	/** Date.now() of it. */
	at: number;
	branch: string;
	sha: string;
	tip: string | null;
	kind: "latest" | "newer" | "noBranch";
	count: number | null;
}

/** Both numbers: the player may pick the other channel. null - it has none. */
export interface StoredVersions extends Record<Channel, string | null> {
	at: number;
	kind: "versions";
}

/** null - GitHub said nothing: there is nothing to keep. */
export function toStore({ kind, branch, sha, tip, count, versions }: UpdateAnswer, at: number): Stored | null {
	if (kind === "versions") {
		return versions && { at, kind, main: versions.main, stage: versions.stage };
	}
	const answered = kind === "latest" || kind === "newer" || kind === "noBranch";
	return answered && branch !== null && sha !== null ? { at, branch, sha, tip, kind, count } : null;
}

export type News =
	| { kind: "unknown" }
	| { kind: "latest" | "newer" | "noBranch"; count: number | null; at: number }
	/** By the numbers, for a folder from an archive: `version` is the one of the channel. "older" - an update would take the player back. */
	| { kind: "newer" | "older"; version: string; own: string; at: number };

/** A folder from an archive: its number, and the channel it is compared with. */
export interface Archive {
	own: string | null;
	channel: Channel;
}

/** What the kept answer says of the folder as it is now: it may have been updated since, or stand on another channel. */
export function newsOf(folder: Folder | null, stored: Stored | null, archive: Archive | null = null): News {
	if (folder?.kind === "zip") {
		return archive && stored?.kind === "versions" ? archiveNews(archive, stored) : { kind: "unknown" };
	}
	if (folder?.kind !== "git" || !stored || stored.kind === "versions" || stored.branch !== folder.branch) {
		return { kind: "unknown" };
	}
	const { at, count, kind } = stored;
	if (folder.sha === stored.tip) {
		return { kind: "latest", count: null, at };
	}
	return folder.sha === stored.sha ? { kind, count, at } : { kind: "unknown" };
}

function archiveNews({ own, channel }: Archive, { at, [channel]: version }: StoredVersions): News {
	const order = own === null || version === null ? null : compareProjects(own, version);
	if (own === null || version === null || order === null) {
		return { kind: "unknown" };
	}
	return order === 0 ? { kind: "latest", count: null, at } : { kind: order < 0 ? "newer" : "older", version, own, at };
}

/** GitHub is asked at the start not more often than this. */
export const CHECK_PAUSE_MS = 6 * 3_600_000;

/** An answer, or its want, counts as a try; "closed" does not: nobody was asked. */
export function wasTried(kind: UpdateAnswer["kind"]): boolean {
	return kind !== "closed";
}

/** Whether the pause is over. `tried` - when GitHub was asked last, whether it answered or not. */
export function askedLongAgo(tried: number | null, now: number): boolean {
	const passed = tried === null ? Number.POSITIVE_INFINITY : now - tried;
	// A time ahead of the clock: the clock was put back.
	return passed < 0 || passed >= CHECK_PAUSE_MS;
}

/** Whether the launcher asks GitHub about the project by itself at its start. */
export function dueCheck(enabled: boolean, folder: Folder | null, tried: number | null, now: number): boolean {
	return enabled && checksProject(folder) && askedLongAgo(tried, now);
}

/** Whether there is anything to ask GitHub about the project: what the launcher does not update, it does not compare. */
export function checksProject(folder: Folder | null): boolean {
	return folder !== null && updatedBy(folder) !== "wizard";
}

const ANSWER_KEY = "l2sp.update";
const TRIED_KEY = "l2sp.updateTried";
/** Its own: an archive turned into a folder on a channel is asked about at the next start. */
const TRIED_ARCHIVE_KEY = "l2sp.updateTriedArchive";
const CHECKS_KEY = "l2sp.updateCheck";
const OFF = "off";

const isText = (value: unknown): value is string => typeof value === "string";
const isNumber = (value: unknown): value is number => typeof value === "number" && Number.isFinite(value);

/** null - there is none, or it is spoiled. */
export function readStored(text: string | null): Stored | null {
	let kept: Partial<Record<keyof StoredCommit | keyof StoredVersions, unknown>> | null;
	try {
		kept = JSON.parse(text ?? "null");
	} catch {
		return null;
	}
	const { at, branch, sha, tip, kind, count, main, stage } = kept ?? {};
	if (kind === "versions") {
		const isPart = (value: unknown): value is string | null => value === null || isProjectVersion(value);
		return isNumber(at) && isPart(main) && isPart(stage) ? { at, kind, main, stage } : null;
	}
	const known = kind === "latest" || kind === "newer" || kind === "noBranch";
	if (!isNumber(at) || !isText(branch) || !isText(sha) || !known) {
		return null;
	}
	return { at, branch, sha, tip: isText(tip) ? tip : null, kind, count: isNumber(count) ? count : null };
}

export function storedAnswer(): Stored | null {
	return readStored(localStorage.getItem(ANSWER_KEY));
}

export function saveAnswer(stored: Stored): void {
	localStorage.setItem(ANSWER_KEY, JSON.stringify(stored));
}

/** null - there was none, or it is spoiled. */
export function readTried(text: string | null): number | null {
	return text !== null && /^\d+$/.test(text) ? Number(text) : null;
}

export function lastTried(archive: boolean): number | null {
	return readTried(localStorage.getItem(archive ? TRIED_ARCHIVE_KEY : TRIED_KEY));
}

export function saveTried(archive: boolean, at: number): void {
	localStorage.setItem(archive ? TRIED_ARCHIVE_KEY : TRIED_KEY, String(at));
}

export function checksUpdates(): boolean {
	return localStorage.getItem(CHECKS_KEY) !== OFF;
}

export function saveChecksUpdates(checks: boolean): void {
	if (checks) {
		localStorage.removeItem(CHECKS_KEY);
	} else {
		localStorage.setItem(CHECKS_KEY, OFF);
	}
}

/** "There is an update" on Home. */
export function offersUpdate(setup: Setup | null, news: News): boolean {
	return setup !== null && setup.job === null && elsewhere(setup) === null && checksProject(setup.folder) && news.kind === "newer";
}

/** Nothing stands in the way of any work. */
function free(setup: Setup, busy: Busy | null): boolean {
	return setup.job === null && setup.closed === null && busy === null;
}

export function mayInstall(setup: Setup, busy: Busy | null): boolean {
	return free(setup, busy) && setup.install.closed === null && setup.install.stages.length > 0;
}

/** Without news the button works too: the step looks for itself. The channel of an archive is updated even when the number is the same, for
 * so the folder learns of it, and never back; what broke off goes on whatever the numbers say. */
export function mayUpdate(setup: Setup, busy: Busy | null, news: News, picked: Channel | null): boolean {
	const by = updatedBy(setup.folder);
	const wanted = by === "pick" ? picked !== null && (setup.unfinished || news.kind !== "older") : by === "channel" && (setup.unfinished || (news.kind !== "latest" && news.kind !== "noBranch"));
	return free(setup, busy) && updateClosed(setup) === null && wanted;
}

/** Why "Update" is closed; null - it is not. A world that is not whole waits for its work, and an update that broke off comes even before it. */
export function updateClosed({ closed, install }: Setup): WordKey | null {
	return install.closed === "halfWorld" ? "setup.installClosed.halfWorld" : closed && `setup.closed.${closed}`;
}

/** The world is not asked: the model comes beside it. */
export function mayInstallLlm(setup: Setup, busy: Busy | null): boolean {
	return setup.job === null && closedFor("llm", setup) === null && busy === null && setup.install.llm !== null;
}

/** The same of the game. Whether the disk has room for it is said beside its button (client.ts). */
export function mayInstallClient(setup: Setup, busy: Busy | null): boolean {
	return setup.job === null && closedFor("client", setup) === null && busy === null && setup.install.client !== null;
}

/** And of the voice (voice.ts). */
export function mayInstallVoice(setup: Setup, busy: Busy | null): boolean {
	return setup.job === null && closedFor("voice", setup) === null && busy === null && setup.install.voice !== null;
}

/** Why this work cannot be begun now; null - it can. */
export function closedFor(kind: JobKind, setup: Setup): WordKey | null {
	const { closed } = setup;
	if (kind === "update") {
		return updateClosed(setup);
	}
	const byTheWorld = closed === "world" || closed === "unknown";
	return closed && !((kind === "llm" || kind === "client" || kind === "voice") && byTheWorld) ? `setup.closed.${closed}` : null;
}

/** Such a work once more (repeatOf). An update is repeated whatever GitHub says, but not back; a repair is offered only while it is open. */
export function mayRepeat(kind: JobKind, setup: Setup, busy: Busy | null, picked: Channel | null, news: News = { kind: "unknown" }): boolean {
	if (isRepair(kind)) {
		return free(setup, busy) && repairClosed(setup) === null;
	}
	switch (kind) {
		case "llm":
			return mayInstallLlm(setup, busy);
		case "client":
			return mayInstallClient(setup, busy);
		case "voice":
			return mayInstallVoice(setup, busy);
		case "install":
			return mayInstall(setup, busy);
		default:
			return mayUpdate({ ...setup, unfinished: setup.unfinished || news.kind !== "older" }, busy, news, picked);
	}
}

/** `sleep` - the player agreed that the world falls asleep first; `takes` - what the installation brings beside the server, `population` - the bots
 * it orders. "llm",
 * "client" and "voice" are what is left of the last work: with those after it, if they were left too. */
export function orderOf(kind: SetupKind, setup: Setup, picked: Channel | null, sleep: boolean, takes: Which, population: Waves | null = null): Order {
	const { install, last, folder } = setup;
	const left = last ? asideLeft(last, setup) : which(() => false);
	switch (kind) {
		case "llm":
			return { kind: "installLlm", client: left.client, voice: left.voice };
		case "client":
			return { kind: "installClient", voice: left.voice };
		case "voice":
			return { kind: "installVoice" };
		case "install":
			return { kind, sleep, ...which((one) => takes[one] && install[one] !== null), population };
		case "update":
			return { kind, sleep, channel: folder.kind === "zip" ? picked : null };
	}
}

export interface ConsentWords {
	title: WordKey;
	go: WordKey;
	lines: WordKey[];
}

/** The question before the work while the world is awake. */
export function consentOf(kind: SetupKind, setup: Setup): ConsentWords {
	const what = kind === "update" ? "update" : isRebuild(setup.install.stages) ? "rebuild" : "install";
	return { title: `setup.ask.${what}`, go: `setup.ask.${what}.go`, lines: ["setup.ask.saved", "setup.ask.after"] };
}

/** The question before the window closes while the server is being changed. */
export function closingJob({ kind, now, stages }: Pick<Job, "kind" | "now" | "stages">): { title: WordKey; text: WordKey[] } {
	const lasts = stages.at(-1)?.state === "running";
	if (isRepair(kind)) {
		return closingRepair(kind, lasts);
	}
	const install = kind === "install";
	const title = install ? "close.install.title" : "close.update.title";
	if (now.phase === "look") {
		return { title, text: ["close.update.look"] };
	}
	if (now.phase === "asleep") {
		// Without the launcher nobody closes the neighbours of the game server either.
		return { title, text: [install ? "close.install.asleep" : "close.update.asleep", "close.stopping.followed"] };
	}
	return { title, text: [install ? (lasts ? "close.install.last" : "close.install.goes") : "close.update.goes"] };
}

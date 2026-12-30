// The page "Setup": the course of the installation or of the update with its end, what is missing on the server, the version.
import { useId, useState, type ReactNode } from "react";
import { comes, elsewhere, type Which } from "../aside";
import { maySwitch } from "../channelSwitch";
import { comesWithServer, needGb, offersEntry, roomFor, saveClientChoice, storedClientChoice, takesClient } from "../client";
import { useWords, type WordKey } from "../i18n";
import { saveChoice, storedChoice, takesLlm } from "../llm";
import { installChoice, offersPopulation, savePopulationChoice, storedPopulationChoice, withInstall, type Choice } from "../population";
import type { Busy, Check, ProjectState, Setup as SetupState } from "../project";
import { isRepair } from "../repair";
import {
	consentOf,
	geodataHint,
	installClosed,
	isRebuild,
	lastSetup,
	mainButton,
	mayInstall,
	needsNewLauncher,
	orderOf,
	repeatOf,
	serverBeyondPlan,
	wholeMinutes,
	type Channel,
	type SetupKind,
} from "../setup";
import { roomForVoice, saveVoiceChoice, storedVoiceChoice, takesVoice } from "../voice";
import { ChannelSwitch } from "./ChannelSwitch";
import { ClientCard, ClientTick, EntryBlock } from "./ClientCard";
import { CourseCard, EndCard, LocalAiButton, NotBegun } from "./Course";
import { FilePath } from "./FilePath";
import { WIZARD_FILE } from "./files";
import { Icon } from "./icons";
import { LlmTick } from "./LlmCard";
import type { LauncherUpdates } from "./NewLauncher";
import { PageHead } from "./PageHead";
import { PopulationTick } from "./Population";
import { Question } from "./Question";
import { OldLauncherCard, VersionCard, type Updates } from "./SetupUpdate";
import { Unready } from "./Unready";
import { VoiceTick } from "./VoiceCard";

/** The geodata the launcher does not put in place by itself: what to do with it, and the folder for it. */
function Geodata({ check: { busy, perform }, word, root }: { check: Check; word: WordKey; root: string | null }) {
	const { t } = useWords();
	return (
		<div className="setup-geodata">
			<p>{t(word, { file: WIZARD_FILE })}</p>
			{root && (
				<p>
					<FilePath path={`${root}\\geodata_src`} />
				</p>
			)}
			<button
				type="button"
				className="secondary action"
				aria-disabled={busy !== null}
				onClick={() => busy === null && perform({ kind: "geodataFolder" })}
			>
				<Icon name="folder" size={20} />
				<span>{t("setup.geodata.open")}</span>
			</button>
		</div>
	);
}

interface ServerProps {
	check: Check;
	state: ProjectState;
	setup: SetupState;
	/** The ticks of the bot AI model, of the game and of the voice. */
	takes: Which;
	/** The tick of the bots that settle the world, and what is chosen under it; wrong - one of the numbers is. */
	bots: { takes: boolean; choice: Choice; wrong: boolean };
	/** As of the end above. */
	main: boolean;
	onLlm: (llm: boolean) => void;
	onClient: (client: boolean) => void;
	onVoice: (voice: boolean) => void;
	onBots: (bots: boolean) => void;
	onChoice: (choice: Choice) => void;
	onInstall: () => void;
	onLocalAi: () => void;
	onMemory: () => void;
}

function ServerCard({ check, state, setup, takes, bots, main, onLlm, onClient, onVoice, onBots, onChoice, onInstall, onLocalAi, onMemory }: ServerProps) {
	const { t } = useWords();
	const id = useId();
	const { install } = setup;
	const last = lastSetup(setup);
	const { stages } = install;
	// In a folder nothing can be set up in there is nothing to add to it either.
	const other = elsewhere(setup);
	const offer = install.closed || other ? null : install.llm;
	const game = comesWithServer(setup) ? install.client : null;
	const voice = install.closed || other ? null : install.voice;
	const speaks = voice !== null && takes.voice;
	const model = offer !== null && takes.llm;
	const seconds = install.seconds + (model ? offer.seconds : 0) + (game && takes.client ? game.seconds : 0) + (speaks ? voice.seconds : 0);
	const net = model || (game !== null && takes.client) || speaks || stages.includes("geodataGet");
	const closed = installClosed(setup) ?? (bots.wrong ? "population.fix" : null);
	const rebuild = isRebuild(stages);
	const others = serverBeyondPlan(state).map((part) => t(`component.${part}`));
	const hint = geodataHint(install);
	const open = mayInstall(setup, check.busy) && !bots.wrong;
	const begins = check.busy === "install";
	const word = begins ? "setup.begins" : rebuild ? "setup.server.rebuild" : "setup.server.install";
	return (
		<section className="panel card">
			<h2>
				<Icon name="install" size={28} />
				<span>{t("setup.server.title")}</span>
			</h2>
			{stages.length > 0 ? (
				<>
					{/* In a folder it cannot be done in the launcher does not promise to do it. */}
					<p>{t(rebuild ? "setup.server.rebuildAbout" : install.closed ? "setup.server.left" : "setup.server.about")}</p>
					{!rebuild && (
						<ul className="points">
							{stages.map((stage) => (
								<li key={stage}>{t(`setup.stage.${stage}`)}</li>
							))}
						</ul>
					)}
					{offer && <LlmTick offer={offer} takes={takes.llm} closed={check.busy !== null} onTake={onLlm} />}
					{game && <ClientTick check={check} offer={game} room={roomFor(install, state.client, { server: true, llm: takes.llm })} takes={takes.client} onTake={onClient} />}
					{voice && <VoiceTick offer={voice} room={roomForVoice(install, state.client, { server: true, llm: takes.llm, client: takes.client })} takes={takes.voice} closed={check.busy !== null} onTake={onVoice} />}
					{state.population && offersPopulation(setup, state.population) && (
						<PopulationTick view={state.population} memory={state.serverMemory} onMemory={onMemory} takes={bots.takes} choice={bots.choice} closed={check.busy !== null} onTake={onBots} onChoice={onChoice} />
					)}
					<p className="tone-quiet">
						{t(stages.includes("core") ? "setup.server.time" : net ? "setup.server.timeNet" : "setup.server.timeShort", { minutes: wholeMinutes(seconds), disk: needGb(install.needed) })}
						{model && ` ${t("setup.server.diskLlm")}`}
					</p>
					<div className="actions">
						<button
							type="button"
							className={`${main ? "primary" : "secondary"} action`}
							aria-disabled={!open}
							aria-describedby={closed ? `${id}-note` : undefined}
							onClick={() => open && onInstall()}
						>
							{(begins || closed) && <Icon name={begins ? "checking" : "lock"} size={20} />}
							<span>{t(word)}</span>
						</button>
						{closed && (
							<p id={`${id}-note`} className="action-note">
								{t(closed, { file: WIZARD_FILE })}
							</p>
						)}
					</div>
				</>
			) : (
				others.length === 0 && (
					<p className="line">
						<span className="tone-ok">
							<Icon name="ok" size={20} />
						</span>
						<span>{t("setup.server.ready")}</span>
					</p>
				)
			)}
			{/* The card of the end says it with a button of its own. */}
			{stages.length === 0 && install.llm && !last && !other && (
				<div className="actions">
					<LocalAiButton onPress={onLocalAi} />
					<p className="action-note">{t("setup.left.llm")}</p>
				</div>
			)}
			{stages.length === 0 && other === "llm" && <p className="tone-quiet">{t("setup.closed.llmElsewhere")}</p>}
			{others.length > 0 && <p className="tone-attention">{t("home.wizardRest", { list: others, file: WIZARD_FILE })}</p>}
			{hint && <Geodata check={check} word={hint} root={state.root.state === "found" ? state.root.path : null} />}
		</section>
	);
}

/** Why the last press did nothing. How a work that was begun ended is said by its card. */
function Refusal({ check: { refused, setupFailure } }: { check: Check }) {
	const { t } = useWords();
	const kind = refused?.order.kind;
	const lines: ReactNode[] = [];
	if (refused && (kind === "install" || kind === "update" || kind === "switch" || kind === "installLlm" || kind === "setupLog" || kind === "geodataFolder")) {
		lines.push(
			<p key="refused" className="tone-error">
				{t("setup.refused", { details: refused.details })}
			</p>,
		);
	}
	// A repair that was not begun is said of on its own page, the game and the voice in their own cards, a download that did not stop
	// beside its button.
	const elsewhereSaid: (Busy | undefined)[] = ["repair", "databaseWindow", "installClient", "installVoice", "stopLoading"];
	if (setupFailure && !elsewhereSaid.includes(setupFailure.of)) {
		lines.push(<NotBegun key="failure" failure={setupFailure} />);
	}
	return (
		<div role="status" className="setup-lines head-failure">
			{lines}
		</div>
	);
}

interface Props {
	check: Check;
	updates: Updates;
	/** What GitHub said of the launcher itself. */
	launcher: LauncherUpdates;
	/** The way of the button on Home, and Home itself. */
	onWake: () => void;
	/** The card of the bot AI model on "Intelligence". */
	onLocalAi: () => void;
	/** The card of the memory of the server on "Settings". */
	onMemory: () => void;
}

export function Setup({ check, updates, launcher, onWake, onLocalAi, onMemory }: Props) {
	const { t } = useWords();
	/** The question whether the world may fall asleep. */
	const [asked, setAsked] = useState<SetupKind | null>(null);
	/** Whether the model comes with the server; null - the video card decides. */
	const [choice, setChoice] = useState(storedChoice);
	/** The window with the channels is open; `to` - the one a switch that did not come out was to. */
	const [turning, setTurning] = useState<{ to: Channel | null } | null>(null);
	const { data, perform } = check;
	const { picked } = updates;
	const [wantsClient, setWantsClient] = useState(storedClientChoice);
	const [wantsVoice, setWantsVoice] = useState(storedVoiceChoice);
	const [wantsBots, setWantsBots] = useState(storedPopulationChoice);
	/** null - he has not touched it. */
	const [chosen, setChosen] = useState<Choice | null>(null);
	const setup = data?.setup ?? null;
	const bots = installChoice(chosen, setup);
	const client = data?.client ?? null;
	const llm = takesLlm(setup?.install.llm ?? null, choice);
	const room = setup && roomFor(setup.install, client, { server: true, llm });
	const game = room !== null && takesClient(setup?.install.client ?? null, room, wantsClient);
	const takes: Which = { llm, client: game, voice: setup !== null && takesVoice(setup.install.voice, roomForVoice(setup.install, client, { server: true, llm, client: game }), wantsVoice) };
	const population = setup ? withInstall(setup, data?.population ?? null, wantsBots, bots) : { waves: null, wrong: false };
	const choose = (takes: boolean) => {
		saveChoice(takes);
		setChoice(takes);
	};
	const chooseClient = (takes: boolean) => {
		saveClientChoice(takes);
		setWantsClient(takes);
	};
	const chooseVoice = (takes: boolean) => {
		saveVoiceChoice(takes);
		setWantsVoice(takes);
	};
	const chooseBots = (takes: boolean) => {
		savePopulationChoice(takes);
		setWantsBots(takes);
	};

	const order = (kind: SetupKind, setup: SetupState, sleep: boolean) => {
		if (kind === "update") {
			updates.switchTo(null);
		}
		perform(orderOf(kind, setup, picked, sleep, takes, population.waves));
	};
	const begin = (kind: SetupKind) => {
		if (setup?.needsSleep && (kind === "install" || kind === "update")) {
			setAsked(kind);
		} else if (setup) {
			order(kind, setup, false);
		}
	};

	const last = setup && lastSetup(setup);
	const repeat = () => {
		const kind = last && repeatOf(last, setup);
		if (kind === "update" && updates.switching) {
			// Its window asks once more: the numbers may be others by now.
			setTurning({ to: updates.switching });
		} else if (kind && !isRepair(kind)) {
			begin(kind);
		}
	};
	const main = setup && mainButton(setup, updates.news);
	const gameCard = setup && client && !comesWithServer(setup) && <ClientCard check={check} setup={setup} client={client} main={main === "client"} />;
	const consent = asked && setup && consentOf(asked, setup);
	return (
		// As high as the window, and what does not fit scrolls inside: it asks for no height of the window (App.tsx).
		<section className="section section-fill setup-screen">
			<PageHead title={t("setup.title")} subtitle={t("setup.subtitle")} />
			<div className="setup-cards tab-panel-scroll">
				<Refusal check={check} />
				{!data || !setup ? (
					<Unready check={check} />
				) : setup.job ? (
					<>
						{comes(setup.job, "client") && offersEntry(data) && (
							<section className="panel card">
								<EntryBlock check={check} />
							</section>
						)}
						<CourseCard check={check} state={data} job={setup.job} onWake={onWake} />
						{/* The model comes: the game can be thought of already. */}
						{setup.job.background && !comes(setup.job, "client") && gameCard}
					</>
				) : (
					<>
						{last && (
							<EndCard
								check={check}
								state={data}
								setup={setup}
								last={last}
								picked={picked}
								news={updates.news}
								wrong={population.wrong && repeatOf(last, setup) === "install" ? "population.fix" : null}
								main={main === "end"}
								onRepeat={repeat}
								onWake={onWake}
								onLocalAi={onLocalAi}
							/>
						)}
						{needsNewLauncher(setup) && <OldLauncherCard own={data.version} launcher={launcher} />}
						<ServerCard
							check={check}
							state={data}
							setup={setup}
							takes={takes}
							bots={{ takes: wantsBots, choice: bots, wrong: population.wrong }}
							main={main === "server"}
							onLlm={choose}
							onClient={chooseClient}
							onVoice={chooseVoice}
							onBots={chooseBots}
							onChoice={setChosen}
							onInstall={() => begin("install")}
							onLocalAi={onLocalAi}
							onMemory={onMemory}
						/>
						{gameCard}
						<VersionCard
							check={check}
							state={data}
							setup={setup}
							updates={updates}
							main={main === "version"}
							onUpdate={() => begin("update")}
							onSwitch={() => setTurning({ to: null })}
						/>
					</>
				)}
			</div>
			{asked && setup && consent && (
				<Question
					icon="world"
					title={t(consent.title)}
					stay={t("setup.ask.stay")}
					go={t(consent.go)}
					onGo={(close) => {
						order(asked, setup, true);
						close();
					}}
					onClosed={() => setAsked(null)}
				>
					{consent.lines.map((line) => (
						<p key={line}>{t(line)}</p>
					))}
				</Question>
			)}
			{turning && setup?.folder.kind === "git" && (
				<ChannelSwitch
					checkChannels={updates.checkChannels}
					branch={setup.folder.branch}
					own={data?.projectVersion ?? null}
					sleeps={setup.needsSleep}
					closed={!maySwitch(setup, check.busy)}
					wanted={turning.to}
					onGo={(channel) => {
						updates.switchTo(channel);
						perform({ kind: "switch", sleep: setup.needsSleep, channel });
					}}
					onClosed={() => setTurning(null)}
				/>
			)}
		</section>
	);
}

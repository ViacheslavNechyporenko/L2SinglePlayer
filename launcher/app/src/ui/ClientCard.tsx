// The game itself: the tick of the page "Setup" and its card there (download it, show the folder with one's own, let that folder go), the
// way into the server, and the same on Home. The rules - src\client.ts.
import { useId, useState, type ReactNode } from "react";
import {
	entryGoes,
	entryLine,
	entryWhy,
	failureWord,
	fixWords,
	forgetWords,
	lockWord,
	mayAllow,
	mayForget,
	mayUseOwn,
	offersEntry,
	offersForget,
	offersOwn,
	roomFor,
	roomWord,
	sizeGb,
	type ClientOffer,
	type ClientView,
	type Room,
} from "../client";
import { useWords } from "../i18n";
import type { Check, Setup } from "../project";
import { closedFor, mayInstallClient, wholeMinutes } from "../setup";
import type { Line } from "../sleep";
import { ENTRY_UNDO_FILE, WIZARD_FILE } from "./files";
import { Icon } from "./icons";
import { Question } from "./Question";

function Lines({ lines }: { lines: (Line | null)[] }) {
	const { t } = useWords();
	return lines.map(
		(line) =>
			line && (
				<p key={line.word} className={line.tone === "quiet" ? undefined : `tone-${line.tone}`}>
					{t(line.word, line.args)}
				</p>
			),
	);
}

function Details({ text }: { text: string | null | undefined }) {
	return text ? <p className="path setup-details">{text}</p> : null;
}

function NoRoom({ room }: { room: Room }) {
	const { t } = useWords();
	const no = roomWord(room);
	return (
		no && (
			<p className="line tone-attention">
				<Icon name="attention" size={20} />
				<span>{t(no.word, no.args)}</span>
			</p>
		)
	);
}

/** Windows shows its window for folders; the page is told only how it has ended. */
export function OwnFolder({ check: { data, busy, perform } }: { check: Check }) {
	const { t } = useWords();
	const id = useId();
	const client = data?.client ?? null;
	const may = mayUseOwn(client, busy);
	const picks = busy === "useOwnClient";
	const goes = picks || client?.work != null;
	const lock = lockWord(client);
	return (
		offersOwn(client) && (
			<div className="client-own">
				{/* Not `disabled`: it would lose the focus of the keyboard while the folder is looked for. */}
				<button type="button" className="secondary action" aria-disabled={!may} aria-describedby={`${id}-note`} onClick={() => may && perform({ kind: "useOwnClient" })}>
					<Icon name={goes ? "checking" : lock ? "lock" : "folder"} size={20} />
					<span>{t("client.own.go")}</span>
				</button>
				<p id={`${id}-note`} className="action-note" role="status">
					{t(picks ? "client.own.goes" : (lock ?? "client.own.about"))}
				</p>
			</div>
		)
	);
}

interface TickProps {
	check: Check;
	offer: ClientOffer;
	room: Room;
	takes: boolean;
	onTake: (takes: boolean) => void;
}

/** Whether "Install" brings the game too. Without room for it the tick is off, and it says why. */
export function ClientTick({ check, offer, room, takes, onTake }: TickProps) {
	const { t } = useWords();
	const id = useId();
	const closed = check.busy !== null || !room.enough;
	const entry = check.data?.client?.entry.kind;
	return (
		<div className="llm-tick">
			<label className="check">
				<input type="checkbox" checked={takes} aria-disabled={closed} aria-describedby={`${id}-about`} onChange={({ target }) => closed || onTake(target.checked)} />
				<span>{t("client.title")}</span>
				<span className="tone-quiet">{t("client.size", { get: sizeGb(offer.bytes), disk: sizeGb(offer.disk) })}</span>
			</label>
			<div id={`${id}-about`} className="llm-about">
				<NoRoom room={room} />
				<p className="tone-quiet">{t("client.gives")}</p>
				{takes && entry !== undefined && entry !== "open" && <p className="tone-quiet">{t("client.entry.why")}</p>}
			</div>
			<OwnFolder check={check} />
		</div>
	);
}

/** The way into the server: why Windows will ask, its question, how it has ended. */
export function EntryBlock({ check: { data, busy, perform } }: { check: Check }) {
	const { t } = useWords();
	const entry = data && offersEntry(data);
	if (!entry) {
		return null;
	}
	const may = mayAllow(entry, busy);
	const asks = entryGoes(entry) || busy === "allowEntry";
	const why = entryWhy(entry);
	return (
		<div className="client-entry" role="status">
			<Lines lines={[entryLine(entry), why && { word: why, tone: "quiet" }]} />
			{entry.kind === "failed" && <Details text={entry.failure.details} />}
			{!asks && <p className="tone-quiet">{t("client.entry.why")}</p>}
			<button type="button" className="secondary action" aria-disabled={!may} onClick={() => may && perform({ kind: "allowEntry" })}>
				{asks && <Icon name="checking" size={20} />}
				<span>{t("client.entry.go")}</span>
			</button>
		</div>
	);
}

/** Why the last press about the game did nothing. */
export function ClientFailure({ check: { data, refused, clientFailure, setupFailure } }: { check: Check }) {
	const { t } = useWords();
	const kind = refused?.order.kind;
	const isHere = kind === "useOwnClient" || kind === "forgetClient" || kind === "allowEntry" || kind === "installClient";
	const failure = clientFailure ?? (setupFailure?.of === "installClient" ? setupFailure : null) ?? data?.client?.failure ?? null;
	if (isHere) {
		return <p className="tone-error">{t("setup.refused", { details: refused?.details })}</p>;
	}
	return (
		failure && (
			<div className="setup-lines" role="status">
				<p className="tone-attention">{t(failureWord(failure))}</p>
				<Details text={failure.details} />
			</div>
		)
	);
}

/** What the game has of the fixes of the project. */
export function Fixes({ client }: { client: ClientView }) {
	const { t } = useWords();
	const { put, not } = fixWords(client);
	return (
		<>
			{put.length > 0 && <p className="tone-quiet">{t("client.put", { list: put.map((word) => t(word)) })}</p>}
			{not.length > 0 && <p className="tone-quiet">{t("client.notPut", { list: not.map((word) => t(word)) })}</p>}
		</>
	);
}

function Forget({ check: { busy, perform }, client }: { check: Check; client: Extract<ClientView, { path: string }> }) {
	const { t } = useWords();
	const id = useId();
	const [asks, setAsks] = useState(false);
	const may = mayForget(client, busy);
	const goes = busy === "forgetClient" || client.work === "returning";
	const lock = lockWord(client);
	const { title, go, lines } = forgetWords(client, ENTRY_UNDO_FILE);
	return (
		<div className="actions">
			<button type="button" className="secondary action" aria-disabled={!may} aria-describedby={lock ? `${id}-note` : undefined} onClick={() => may && setAsks(true)}>
				{(goes || lock) && <Icon name={goes ? "checking" : "lock"} size={20} />}
				<span>{t(goes ? "client.forget.goes" : client.place === "lost" ? "client.forget.buttonLost" : "client.forget.button")}</span>
			</button>
			{lock && (
				<p id={`${id}-note`} className="action-note">
					{t(lock)}
				</p>
			)}
			{asks && (
				<Question
					icon="folder"
					title={t(title)}
					stay={t("setup.ask.stay")}
					go={t(go)}
					onGo={(close) => {
						perform({ kind: "forgetClient" });
						close();
					}}
					onClosed={() => setAsks(false)}
				>
					{lines.map(({ word, args, tone }) => (
						<p key={word} className={tone === "quiet" ? undefined : `tone-${tone}`}>
							{t(word, args)}
						</p>
					))}
				</Question>
			)}
		</div>
	);
}

interface GetProps {
	check: Check;
	setup: Setup;
	/** The looks of the button. */
	look: "primary action" | "secondary action" | "primary start";
	describedBy?: string;
}

/** Downloads the game, beside whatever the world does. */
function GetClient({ check: { data, busy, perform }, setup, look, describedBy }: GetProps) {
	const { t } = useWords();
	const { enough } = roomFor(setup.install, data?.client ?? null, { server: false, llm: false });
	const may = enough && mayInstallClient(setup, busy);
	const begins = busy === "installClient";
	return (
		<button type="button" className={look} aria-disabled={!may} aria-describedby={describedBy} onClick={() => may && perform({ kind: "installClient", voice: false })}>
			{(begins || !enough || closedFor("client", setup)) && <Icon name={begins ? "checking" : "lock"} size={20} />}
			<span>{t(begins ? "setup.begins" : "client.get")}</span>
		</button>
	);
}

/** How big the game is, how long it takes, and what stands in the way of it. */
function AboutOffer({ setup, client, offer }: { setup: Setup; client: ClientView | null; offer: ClientOffer }) {
	const { t } = useWords();
	const closed = closedFor("client", setup);
	return (
		<>
			<p className="tone-quiet">
				{t("client.size", { get: sizeGb(offer.bytes), disk: sizeGb(offer.disk) })}. {t("setup.server.timeNet", { minutes: wholeMinutes(offer.seconds) })} {t("client.beside")}
			</p>
			<NoRoom room={roomFor(setup.install, client, { server: false, llm: false })} />
			{closed && <p>{t(closed)}</p>}
		</>
	);
}

interface CardProps {
	check: Check;
	setup: Setup;
	client: ClientView;
	/** Its button is the main one of the page. */
	main: boolean;
}

export function ClientCard({ check, setup, client, main }: CardProps) {
	const { t } = useWords();
	const { client: offer } = setup.install;
	const id = useId();
	const place = (): ReactNode => {
		switch (client.place) {
			case "here":
				return <p>{t("client.here")}</p>;
			case "own":
				return <p>{t("msg.client.own", { path: client.path })}</p>;
			case "lost":
				return <p className="tone-attention">{t("msg.client.lost", { path: client.path })}</p>;
			case "none":
				return client.work ? (
					<p role="status">{t(`client.work.${client.work}`)}</p>
				) : setup.closed === "clientElsewhere" ? (
					<p>{t("setup.closed.clientElsewhere")}</p>
				) : offer ? (
					<>
						<p>{t("client.gives")}</p>
						<div id={`${id}-about`} className="setup-lines">
							<AboutOffer setup={setup} client={client} offer={offer} />
							{client.entry.kind !== "open" && <p className="tone-quiet">{t("client.entry.why")}</p>}
						</div>
						<div className="actions">
							<GetClient check={check} setup={setup} look={main ? "primary action" : "secondary action"} describedBy={`${id}-about`} />
						</div>
						<OwnFolder check={check} />
					</>
				) : (
					<p className="tone-attention">{t("setup.left.client", { file: WIZARD_FILE })}</p>
				);
		}
	};
	return (
		<section className="panel card">
			<h2>
				<Icon name="world" size={28} />
				<span>{t("client.title")}</span>
			</h2>
			{place()}
			<Fixes client={client} />
			<EntryBlock check={check} />
			{offersForget(client) && <Forget check={check} client={client} />}
			<ClientFailure check={check} />
		</section>
	);
}

/** Home: the world works, and "Play" lacks only the game: what gets it stands in the place of the closed button. */
export function HomeGame({ check, setup, client, describedBy }: { check: Check; setup: Setup; client: ClientView; describedBy: string }) {
	const { client: offer } = setup.install;
	return (
		<div className="home-game">
			<GetClient check={check} setup={setup} look="primary start" describedBy={describedBy} />
			{offer && <AboutOffer setup={setup} client={client} offer={offer} />}
			<OwnFolder check={check} />
		</div>
	);
}

// The voice of the companions: the tick of the page "Setup", the line on Home beside "Play" and the card of "Settings". The rules -
// src\voice.ts.
import { useId } from "react";
import type { Room } from "../client";
import { roomWord } from "../client";
import { useWords } from "../i18n";
import type { Check, ProjectState } from "../project";
import { megabytes, wholeMinutes } from "../setup";
import { homeVoice, voiceShown, type VoiceButton, type VoiceOffer, type VoiceShown } from "../voice";
import { NotBegun } from "./Course";
import { WIZARD_FILE } from "./files";
import { Icon } from "./icons";

interface TickProps {
	offer: VoiceOffer;
	room: Room;
	takes: boolean;
	closed: boolean;
	onTake: (takes: boolean) => void;
}

/** Whether "Install" brings the voice too. Without room for it the tick is off, and it says why. */
export function VoiceTick({ offer, room, takes, closed, onTake }: TickProps) {
	const { t } = useWords();
	const id = useId();
	const no = roomWord(room);
	const locked = closed || !room.enough;
	return (
		<div className="llm-tick">
			<label className="check">
				{/* Not `disabled`: it would lose the focus of the keyboard at the very press of "Install". */}
				<input type="checkbox" checked={takes} aria-disabled={locked} aria-describedby={`${id}-about`} onChange={({ target }) => locked || onTake(target.checked)} />
				<span>{t("voice.name")}</span>
				<span className="tone-quiet">{t("voice.size", sizeOf(offer))}</span>
			</label>
			<div id={`${id}-about`} className="llm-about">
				{no && (
					<p className="line tone-attention">
						<Icon name="attention" size={20} />
						<span>{t(no.word, no.args)}</span>
					</p>
				)}
				<p className="tone-quiet">{t("voice.gives")}</p>
				{!takes && !no && <p className="tone-quiet">{t("voice.later")}</p>}
			</div>
		</div>
	);
}

function sizeOf({ bytes, disk }: VoiceOffer): { get: number; disk: number } {
	return { get: megabytes(bytes), disk: megabytes(disk) };
}

function Button({ check: { perform }, button: { word, order, mark }, look, describedBy }: { check: Check; button: VoiceButton; look: "primary" | "secondary"; describedBy: string }) {
	const { t } = useWords();
	// Not `disabled`, as above.
	return (
		<button type="button" className={`${look} action`} aria-disabled={order === null} aria-describedby={describedBy} onClick={() => order && perform(order)}>
			{mark !== "none" && <Icon name={mark === "wait" ? "checking" : "lock"} size={20} />}
			<span>{t(word)}</span>
		</button>
	);
}

/** Why the last press began nothing. */
function Failure({ check: { refused, pressFailure, setupFailure } }: { check: Check }) {
	const { t } = useWords();
	const kind = refused?.order.kind;
	if (kind === "startVoice" || kind === "installVoice" || kind === "companionGuide") {
		return <p className="tone-error">{t("setup.refused", { details: refused?.details })}</p>;
	}
	const pressed = pressFailure?.of === "startVoice" || pressFailure?.of === "companionGuide" ? pressFailure : setupFailure?.of === "installVoice" ? setupFailure : null;
	return (
		pressed && (
			<div className="setup-lines" role="status">
				<NotBegun failure={pressed} />
			</div>
		)
	);
}

function Lines({ shown: { lines } }: { shown: VoiceShown }) {
	const { t } = useWords();
	return lines.map(({ word, args, tone }) => (
		<span key={word} className={tone === "quiet" ? undefined : `tone-${tone}`}>
			{t(word, { file: WIZARD_FILE, ...args })}{" "}
		</span>
	));
}

/** Home: one line and its button, so that the window need not grow. */
export function VoiceBlock({ check }: { check: Check }) {
	const { t } = useWords();
	const id = useId();
	const { data, busy } = check;
	const shown = data && homeVoice(data, busy);
	if (!shown) {
		return null;
	}
	const { button, offer } = shown;
	return (
		<>
			<div className="home-update home-voice">
				<p id={id} role="status">
					<Lines shown={shown} />
					{offer && t("voice.mb", { mb: megabytes(offer.bytes) })}
				</p>
				{button && <Button check={check} button={button} look="secondary" describedBy={id} />}
			</div>
			<Failure check={check} />
		</>
	);
}

/** "Settings": the whole of it, with the way to speak. */
export function VoiceCard({ check, state }: { check: Check; state: ProjectState }) {
	const { t } = useWords();
	const id = useId();
	const { busy, perform } = check;
	const shown = voiceShown(state, busy);
	if (!shown || !state.voice) {
		return null;
	}
	const { button, offer, details } = shown;
	const { engines, guide } = state.voice;
	const here = engines === "ready";
	return (
		<section className="panel card">
			<h2>
				<Icon name="voice" size={28} />
				<span>{t("voice.title")}</span>
			</h2>
			<p>{t("voice.gives")}</p>
			<div id={id} className="setup-lines" role="status">
				<p>
					<Lines shown={shown} />
				</p>
				{details && <p className="path setup-details">{details}</p>}
				{offer && (
					<p className="tone-quiet">
						{t("voice.size", sizeOf(offer))}. {t("setup.server.timeNet", { minutes: wholeMinutes(offer.seconds) })} {t("voice.beside")}
					</p>
				)}
			</div>
			{here && (
				<>
					<p className="tone-quiet">{t("voice.how")}</p>
					<p className="tone-quiet">{t("voice.window")}</p>
				</>
			)}
			<div className="actions">
				{button && <Button check={check} button={button} look="primary" describedBy={id} />}
				{guide && (
					<button type="button" className="secondary action" aria-disabled={busy !== null} onClick={() => busy === null && perform({ kind: "companionGuide" })}>
						<Icon name="report" size={20} />
						<span>{t("voice.guide")}</span>
					</button>
				)}
			</div>
			<Failure check={check} />
		</section>
	);
}

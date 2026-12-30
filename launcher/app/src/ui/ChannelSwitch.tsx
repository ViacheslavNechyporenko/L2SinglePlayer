// The question before the folder goes to another channel: the choice and the agreement in one window.
import { useCallback, useEffect, useId, useState } from "react";
import { turnsOf, wayOf, type Turn } from "../channelSwitch";
import { useWords } from "../i18n";
import type { Core, UpdateAnswer } from "../project";
import { channelWord, type Channel } from "../setup";
import { Icon } from "./icons";
import { Question } from "./Question";
import { failureOf, type CheckFailure } from "./SetupUpdate";

interface Props {
	checkChannels: Core["checkChannels"];
	/** The channel of the folder, and its number. */
	branch: string;
	own: string | null;
	/** The world works: it falls asleep first. */
	sleeps: boolean;
	/** Nothing can be begun at the moment. */
	closed: boolean;
	/** Where the player wanted to the last time. */
	wanted: Channel | null;
	onGo: (channel: Channel) => void;
	onClosed: () => void;
}

export function ChannelSwitch({ checkChannels, branch, own, sleeps, closed, wanted, onGo, onClosed }: Props) {
	const { t } = useWords();
	const id = useId();
	const [picked, setPicked] = useState(wanted);
	const [asking, setAsking] = useState(true);
	const [versions, setVersions] = useState<UpdateAnswer["versions"]>(null);
	const [failure, setFailure] = useState<CheckFailure | null>(null);

	const ask = useCallback(async () => {
		setAsking(true);
		try {
			const answer = await checkChannels();
			setVersions(answer.versions);
			setFailure(answer.versions ? null : failureOf(answer));
		} catch (error) {
			setFailure({ kind: "error", details: String(error) });
		}
		setAsking(false);
	}, [checkChannels]);

	useEffect(() => {
		void ask();
	}, [ask]);

	const turns = turnsOf(branch, own, versions);
	const way = asking ? null : wayOf(turns, picked);
	const open = turns.some(({ state }) => state === "open");
	const asksAgain = !asking && turns.some(({ state }) => state === "unknown");
	return (
		<Question
			icon="again"
			title={t("setup.switch.title")}
			stay={t("setup.switch.stay")}
			go={asking || open ? t(sleeps ? "setup.switch.goAsleep" : "setup.switch.go") : undefined}
			onGo={(close) => {
				if (way) {
					onGo(way.channel);
					close();
				}
			}}
			more={asksAgain ? [{ word: t("setup.check"), onPress: () => void ask() }] : []}
			form
			waits={asking || (open && (!way || closed))}
			onClosed={onClosed}
		>
			<div className="choices choices-two" role="radiogroup" aria-labelledby={`${id}-name`}>
				<span id={`${id}-name`} hidden>
					{t("setup.switch.title")}
				</span>
				{turns.map(({ channel, version, state }) => (
					<label key={channel} className={`choice ${state === "open" ? "" : "choice-closed"}`}>
						<input type="radio" name={id} checked={channel === way?.channel} aria-disabled={state !== "open"} onChange={() => state === "open" && setPicked(channel)} />
						<span className="choice-size">{t(channelWord(channel))}</span>
						<span className="choice-bots">{state === "now" ? t("setup.switch.now", { version: version ?? t("diag.unknown") }) : (version ?? (asking ? "…" : t("diag.unknown")))}</span>
					</label>
				))}
			</div>
			<div role="status" className="setup-lines">
				{asking ? (
					<p className="line">
						<Icon name="checking" size={20} />
						<span>{t("setup.news.checking")}</span>
					</p>
				) : failure ? (
					<>
						<p className="tone-attention">{t(`setup.checkFailed.${failure.kind}`)}</p>
						{failure.details && <p className="path setup-details">{failure.details}</p>}
					</>
				) : (
					turns.map((turn) => <Closed key={turn.channel} turn={turn} />)
				)}
			</div>
			{way && (
				<>
					<p>{t("setup.switch.what")}</p>
					<p>{t(`setup.switch.to.${way.channel}`)}</p>
					{sleeps && <p>{t("setup.ask.saved")}</p>}
				</>
			)}
		</Question>
	);
}

/** Why there is no way to this channel. */
function Closed({ turn: { channel, version, state } }: { turn: Turn }) {
	const { t } = useWords();
	return state === "older" || state === "unknown" ? <p className="tone-attention">{t(`setup.switch.${state}`, { channel: t(channelWord(channel)), version })}</p> : null;
}

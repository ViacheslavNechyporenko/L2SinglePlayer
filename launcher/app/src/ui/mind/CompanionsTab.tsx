// The companions and all that goes with them: the powers of the storyteller, the animated ones, the small talk, the voice.
import type { ReactNode } from "react";
import { isWordKey, useWords, type Translate } from "../../i18n";
import { countText, momentOf, temperOf } from "../../mind";
import { helperState, type BanterPart, type Companion, type ModesPart, type Puppet, type VoicePart } from "../../worldState";
import { Note, useHeld, type Acts } from "./acts";
import { Card, Head, NoPart, Press } from "./pieces";

function agoText(t: Translate, seconds: number | null | undefined): string | null {
	const moment = momentOf(seconds);
	return moment && t(`mind.ago.${moment.unit}`, { count: moment.count });
}

/** A word of the server in the words of the launcher; an unknown one is shown as it is. */
function known(t: Translate, key: string, word: string | undefined): string {
	return isWordKey(key) ? t(key) : word || "—";
}

function Powers({ acts, modes }: { acts: Acts; modes: ModesPart | null | undefined }) {
	const { t } = useWords();
	const { shown: on, hold } = useHeld(modes?.powers === true, acts);
	const press = () => {
		if (!acts.closed) {
			hold(!on, () => acts.run("powers", { kind: "powers", on: !on }));
		}
	};
	return (
		<Card title={t("mind.powers.title")}>
			{modes ? (
				<>
					<div className="mind-row">
						<button type="button" role="switch" className="setting-switch" aria-checked={on} aria-disabled={acts.closed} onClick={press}>
							<span className="setting-knob" aria-hidden="true" />
							<strong>{t("mind.powers.name")}</strong>
						</button>
						<Note acts={acts} place="powers" good={() => ""} />
					</div>
					<p className="mind-small tone-quiet">{t("mind.powers.about")}</p>
				</>
			) : (
				<NoPart part={modes} word="mind.none.modes" />
			)}
		</Card>
	);
}

function Companions({ acts, list }: { acts: Acts; list: Companion[] | null | undefined }) {
	const { t } = useWords();
	if (!list) {
		return (
			<Card title={t("mind.comp.title")}>
				<NoPart part={list} word="mind.none.companions" />
			</Card>
		);
	}
	const temper = (one: Companion): string => {
		const now = temperOf(one);
		return typeof now === "string" ? t(`mind.temper.${now}`) : now.name;
	};
	return (
		<Card title={t("mind.comp.title")} side={<Note acts={acts} place="companions" good={({ name }) => t("mind.comp.released", { name })} />}>
			{list.length > 0 && (
				<table className="mind-table">
					<Head columns={["mind.col.name", "mind.col.owner", "mind.col.state", "mind.col.temper", "mind.col.online", "mind.col.action"]} />
					<tbody>
						{list.map((one) => (
							<tr key={one.name}>
								<td>{one.main ? t("mind.comp.main", { name: one.name }) : one.name}</td>
								<td>{one.owner || "—"}</td>
								<td>{t(!one.serving ? "mind.comp.free" : one.wait ? "mind.comp.waits" : "mind.comp.serves")}</td>
								<td>{temper(one)}</td>
								<td className={one.online ? "tone-ok" : "tone-quiet"}>{t(one.online ? "mind.comp.online" : "mind.comp.offline")}</td>
								<td>
									{one.serving ? (
										<Press
											closed={acts.closed}
											label={t("mind.bot.of", { action: t("mind.comp.release"), name: one.name })}
											onPress={() => void acts.run("companions", { kind: "companionRelease", name: one.name }, one.name)}
										>
											{t("mind.comp.release")}
										</Press>
									) : (
										"—"
									)}
								</td>
							</tr>
						))}
					</tbody>
				</table>
			)}
			{!list.some((one) => one.serving && one.owner) && <p className="tone-quiet">{t("mind.comp.none")}</p>}
		</Card>
	);
}

function Puppets({ acts, list }: { acts: Acts; list: Puppet[] | null | undefined }) {
	const { t } = useWords();
	return (
		<Card title={t("mind.pup.title")} side={<Note acts={acts} place="puppets" good={({ name }) => t("mind.pup.released", { name })} />}>
			{!list && <NoPart part={list} word="mind.none.puppets" />}
			{list?.length === 0 && <p className="tone-quiet">{t("mind.pup.none")}</p>}
			{list && list.length > 0 && (
				<table className="mind-table">
					<Head columns={["mind.col.name", "mind.col.owner", "mind.col.order", "mind.col.kind", "mind.col.temper", "mind.col.action"]} />
					<tbody>
						{list.map((one, index) => (
							<tr key={`${one.owner} ${one.name} ${index}`}>
								<td>{one.name}</td>
								<td>{one.owner || "—"}</td>
								<td>{known(t, `mind.pup.order.${one.order}`, one.order)}</td>
								<td>{known(t, `mind.pup.kind.${one.kind}`, one.kind)}</td>
								<td>{one.temper || "—"}</td>
								<td>
									<Press
										closed={acts.closed}
										label={t("mind.bot.of", { action: t("mind.comp.release"), name: one.name })}
										onPress={() => void acts.run("puppets", { kind: "puppetRelease", owner: one.owner, name: one.name }, one.name)}
									>
										{t("mind.comp.release")}
									</Press>
								</td>
							</tr>
						))}
					</tbody>
				</table>
			)}
		</Card>
	);
}

function Banter({ banter }: { banter: BanterPart | null | undefined }) {
	const { lang, t } = useWords();
	const owners = banter?.owners;
	if (!banter || !owners) {
		return (
			<Card title={t("mind.banter.title")}>
				<NoPart part={banter && owners} word="mind.none.banter" />
			</Card>
		);
	}
	const next = (seconds: number | undefined): string => {
		const moment = banter.enabled ? momentOf(seconds) : null;
		return moment ? t(`mind.after.${moment.unit}`, { count: moment.count }) : "—";
	};
	return (
		<Card title={t("mind.banter.title")}>
			<p className="tone-quiet">
				{banter.enabled ? t("mind.banter.on", { min: countText(lang, banter.min), max: countText(lang, banter.max) }) : t("mind.banter.off")}
			</p>
			{owners.length === 0 ? (
				<p className="tone-quiet">{t("mind.banter.none")}</p>
			) : (
				<table className="mind-table">
					<Head columns={["mind.col.owner", "mind.col.now", "mind.col.topic", "mind.col.talked", "mind.col.last", "mind.col.next"]} />
					<tbody>
						{owners.map((one) => (
							<tr key={one.owner}>
								<td>{one.owner || "—"}</td>
								<td>{t(one.running ? "mind.banter.talking" : "mind.banter.quiet")}</td>
								<td>{one.topic || "—"}</td>
								<td>{one.speakers?.join(", ") || "—"}</td>
								<td>{agoText(t, one.last) ?? t("mind.banter.never")}</td>
								<td>{next(one.next)}</td>
							</tr>
						))}
					</tbody>
				</table>
			)}
		</Card>
	);
}

function Voice({ voice }: { voice: VoicePart | null | undefined }) {
	const { lang, t } = useWords();
	if (!voice) {
		return (
			<Card title={t("mind.voice.title")}>
				<NoPart part={voice} word="mind.none.voice" />
			</Card>
		);
	}
	const helper = helperState(voice);
	const heardAgo = agoText(t, voice.lastHeardAgoSec);
	const facts: [string, ReactNode][] = [
		[
			t("mind.voice.helper"),
			<span className={helper === "alive" ? "tone-ok" : "tone-attention"}>
				{t(`mind.voice.${helper}`, { ago: agoText(t, voice.helperSeenAgoSec) ?? "" })}
			</span>,
		],
		[t("mind.voice.queue"), countText(lang, voice.queue ?? 0)],
		[t("mind.voice.heard"), voice.lastHeard ? `${voice.lastHeard}${heardAgo ? ` (${heardAgo})` : ""}` : "—"],
		[t("mind.voice.to"), voice.lastTo || "—"],
		[t("mind.voice.said"), voice.lastSaid || "—"],
	];
	return (
		<Card title={t("mind.voice.title")}>
			<dl className="mind-facts">
				{facts.map(([name, value]) => (
					<div key={name}>
						<dt>{name}</dt>
						<dd>{value}</dd>
					</div>
				))}
			</dl>
			<p className="mind-small tone-quiet">{t("mind.voice.note")}</p>
		</Card>
	);
}

export function CompanionsTab({ acts }: { acts: Acts }) {
	const { modes, companions, puppets, banter, voice } = acts.parts;
	return (
		<>
			<Powers acts={acts} modes={modes} />
			<Companions acts={acts} list={companions} />
			<Puppets acts={acts} list={puppets} />
			<Banter banter={banter} />
			<Voice voice={voice} />
		</>
	);
}

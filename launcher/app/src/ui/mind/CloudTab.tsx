// The cloud model: whether it can work and for whom, its settings, the key, the test of the connection, what it spent. The test and
// the list of the models go to the cloud only by a press (ADR-2001, 7).
import { useEffect, useId, useState } from "react";
import { useWords, type Translate } from "../../i18n";
import { countText, spendersOf, usdText, type Spenders } from "../../mind";
import { cloudMode, lineOf, modelsOf, modeValues, type CloudMode, type CloudPart, type CloudRequest } from "../../worldState";
import { Note, succeeded, useHeld, wordsOf, type Acts } from "./acts";
import { CloudForm, type CloudDrafts } from "./CloudForm";
import { KeyCard } from "./KeyCard";
import { Bar, Card, Head, Press } from "./pieces";

const MODES: CloudMode[] = ["off", "chosen", "all"];

function whoText(t: Translate, { kind, names, more, reason }: Spenders): string {
	const list = more > 0 ? t("mind.who.more", { names: names.join(", "), count: more }) : names.join(", ");
	switch (kind) {
		case "off":
			return names.length > 0 ? t("mind.who.offMarked", { names: list }) : t("mind.who.off");
		case "notReady":
			return t("mind.who.notReady", { reason: reason?.trim() || t("mind.who.noReason") });
		case "all":
			return names.length > 0 ? t("mind.who.allMarked", { names: list }) : t("mind.who.all");
		default:
			return t(`mind.who.${kind}`, { names: list });
	}
}

function State({ acts, cloud }: { acts: Acts; cloud: CloudPart }) {
	const { t } = useWords();
	const id = useId();
	const real = cloudMode(cloud);
	const { shown: mode, hold } = useHeld(real, acts);
	const word = cloud.ready ? "ready" : cloud.enabled === false ? "off" : "notReady";
	const who = spendersOf(cloud, acts.bots?.bots ?? null);
	const choose = (next: CloudMode) => {
		if (!acts.closed && next !== real) {
			hold(next, () => acts.run("mode", { kind: "cloudSettings", values: modeValues(next) }));
		}
	};
	return (
		<Card
			icon="mind"
			title={t("mind.cloud.title")}
			side={
				<>
					<strong className={`mind-big ${word === "ready" ? "tone-ok" : "tone-attention"}`}>{t(`mind.cloud.${word}`)}</strong>
					<Note acts={acts} place="mode" good={() => ""} />
				</>
			}
		>
			{word === "notReady" && cloud.reason && <p className="tone-attention">{cloud.reason}</p>}
			{cloud.priceNote && <p className="tone-quiet">{cloud.priceNote}</p>}
			{cloud.pauseUntil && <p className="tone-attention">{t("mind.cloud.pause", { time: cloud.pauseUntil })}</p>}
			<div className="choices mind-modes" role="radiogroup" aria-label={t("mind.mode.title")}>
				{MODES.map((one) => (
					<label key={one} className={`choice ${acts.closed ? "choice-closed" : ""}`}>
						<input type="radio" name={id} checked={one === mode} aria-disabled={acts.closed} onChange={() => choose(one)} />
						<span className="choice-size">{t(`mind.mode.${one}`)}</span>
						<span className="choice-bots">{t(`mind.mode.${one}.about`)}</span>
					</label>
				))}
			</div>
			<p className="mind-who" role="status">
				{who && whoText(t, who)}
			</p>
		</Card>
	);
}

function Models({ acts, onModels }: { acts: Acts; onModels: (models: string[]) => void }) {
	const { t } = useWords();
	const ask = () => {
		void acts.run("models", { kind: "cloudModels" }).then((result) => {
			if (result?.kind === "answered" && succeeded(result)) {
				onModels(modelsOf(result.data));
			}
		});
	};
	return (
		<div className="mind-row">
			<Press closed={acts.closed} onPress={ask}>
				{t("mind.models.load")}
			</Press>
			<Note
				acts={acts}
				place="models"
				doing="mind.models.loading"
				good={({ result }) => {
					const count = result.kind === "answered" ? modelsOf(result.data).length : 0;
					return count > 0 ? t("mind.models.found", { count }) : t("mind.models.none");
				}}
			>
				{t("mind.models.note")}
			</Note>
		</div>
	);
}

function Test({ acts }: { acts: Acts }) {
	const { t } = useWords();
	const [strong, setStrong] = useState(false);
	const test = (which: boolean) => {
		setStrong(which);
		void acts.run("test", { kind: "cloudTest", strong: which });
	};
	return (
		<Card title={t("mind.test.title")}>
			<div className="mind-row">
				<Press closed={acts.closed} onPress={() => test(false)}>
					{t("mind.test.fast")}
				</Press>
				<Press closed={acts.closed} onPress={() => test(true)}>
					{t("mind.test.strong")}
				</Press>
			</div>
			<p className="mind-small tone-quiet">{t("mind.test.paid")}</p>
			<Note
				acts={acts}
				place="test"
				doing={strong ? "mind.test.waitStrong" : "mind.test.waitFast"}
				other={({ result }) => {
					// The line of the server says it all, whatever came of the test.
					const line = result.kind === "answered" ? lineOf(result.data) : null;
					return line === null ? null : { ...wordsOf(t, result, ""), text: line };
				}}
				good={() => t("mind.test.silent")}
			/>
		</Card>
	);
}

/** How long the second press of "Reset" is waited for. */
const SURE_MS = 5_000;

function Usage({ acts, cloud }: { acts: Acts; cloud: CloudPart }) {
	const { lang, t } = useWords();
	const [armed, setArmed] = useState(false);
	useEffect(() => {
		if (armed) {
			const timer = setTimeout(() => setArmed(false), SURE_MS);
			return () => clearTimeout(timer);
		}
	}, [armed]);
	const { hour, day, limits } = cloud;
	const count = (value: number) => countText(lang, value);
	const press = () => {
		setArmed(!armed);
		if (armed) {
			void acts.run("reset", { kind: "usageReset" });
		}
	};
	return (
		<Card title={t("mind.usage.title")}>
			<Bar
				label={t("mind.usage.hour", { count: count(hour?.requests ?? 0) })}
				used={(hour?.in ?? 0) + (hour?.out ?? 0)}
				limit={limits?.tokensPerHour}
				show={count}
			/>
			<Bar
				label={t("mind.usage.day", { count: count(day?.requests ?? 0) })}
				used={(day?.in ?? 0) + (day?.out ?? 0)}
				limit={limits?.tokensPerDay}
				show={count}
			/>
			<Bar label={t("mind.usage.usd")} used={day?.usd ?? 0} limit={limits?.usdPerDay} show={usdText} />
			{cloud.usageBroken && <p className="tone-error">{t("mind.usage.broken")}</p>}
			<div className="mind-row">
				<Press look="danger" closed={acts.closed} onPress={press}>
					{t(armed ? "mind.usage.sure" : "mind.usage.reset")}
				</Press>
				{armed ? (
					<p className="mind-note tone-attention" role="status">
						{t("mind.usage.armed")}
					</p>
				) : (
					<Note acts={acts} place="reset" good={() => t("mind.usage.done")} />
				)}
			</div>
		</Card>
	);
}

function Recent({ rows }: { rows: CloudRequest[] }) {
	const { lang, t } = useWords();
	return (
		<Card title={t("mind.recent.title")}>
			{rows.length === 0 ? (
				<p className="tone-quiet">{t("mind.recent.none")}</p>
			) : (
				<table className="mind-table">
					<Head
						columns={["mind.col.time", "mind.col.who", "mind.col.why", "mind.col.model", "mind.col.in", "mind.col.out", "mind.col.ms", "mind.col.result"]}
					/>
					<tbody>
						{rows.map((row, index) => (
							<tr key={index}>
								<td>{row.time}</td>
								<td>{row.bot === "-" ? t("mind.recent.page") : row.bot}</td>
								<td>{row.what}</td>
								<td>{row.model}</td>
								<td className="mind-num">{countText(lang, row.in)}</td>
								<td className="mind-num">{countText(lang, row.out)}</td>
								<td className="mind-num">{countText(lang, row.ms)}</td>
								<td>{row.result}</td>
							</tr>
						))}
					</tbody>
				</table>
			)}
		</Card>
	);
}

/** `cloud` is there: Mind.tsx says it when it is not. */
export function CloudTab({ acts, cloud, shown, drafts, setDrafts }: CloudDrafts & { acts: Acts; cloud: CloudPart; shown: boolean }) {
	const { t } = useWords();
	const [models, setModels] = useState<string[]>([]);
	return (
		<>
			<State acts={acts} cloud={cloud} />
			<CloudForm acts={acts} cloud={cloud} group="cloud" title={t("mind.form.title")} drafts={drafts} setDrafts={setDrafts} models={models}>
				<Models acts={acts} onModels={setModels} />
			</CloudForm>
			<KeyCard acts={acts} cloud={cloud} shown={shown} />
			<Test acts={acts} />
			<Usage acts={acts} cloud={cloud} />
			<Recent rows={cloud.recent ?? []} />
		</>
	);
}

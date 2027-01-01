// The models on this computer: works without a living world too. The switch of the bot AI model (LlmCard) and its slots (LlmSlotsCard) are
// files of the project, the keys of
// life.ini are only read while the world sleeps (SettingRows says so itself).
import { rowsOfTab } from "../../authorSettings";
import { useWords } from "../../i18n";
import type { Check } from "../../project";
import type { WorldScreen } from "../../worldState";
import { LlmCard } from "../LlmCard";
import { LlmSlotsCard } from "../LlmSlotsCard";
import { SettingRows, SettingsState } from "../settings/SettingRows";
import { Card, NoPart } from "./pieces";

interface Props {
	check: Check;
	world: WorldScreen;
	/** The page "Setup". */
	onSetup: () => void;
}

export function LocalTab({ check, world, onSetup }: Props) {
	const { t } = useWords();
	const { data } = check;
	const slots = data?.llmSlots;
	const { settings, parts } = world;
	const rows = rowsOfTab(settings.view?.settings.rows ?? [], "ai");
	const local = parts?.local;
	return (
		<>
			{data?.llm && <LlmCard check={check} data={data} llm={data.llm} onSetup={onSetup} />}
			{slots && <LlmSlotsCard check={check} slots={slots} />}
			<Card title={t("mind.local.title")}>
				{!parts ? (
					<p className="tone-quiet">{t("mind.local.asleep")}</p>
				) : local ? (
					<dl className="mind-facts">
						<div>
							<dt>{t("mind.local.chat")}</dt>
							<dd>{local.chatUrl || "—"}</dd>
						</div>
						<div>
							<dt>{t("mind.local.life")}</dt>
							<dd>{local.lifeUrl || t("mind.local.noLife")}</dd>
						</div>
					</dl>
				) : (
					<NoPart part={local} word="mind.none.local" />
				)}
				<p className="mind-small tone-quiet">{t("mind.local.note")}</p>
			</Card>
			<Card title={t("mind.set.title")}>
				<p className="mind-small tone-quiet">{t("mind.set.note")}</p>
				<SettingsState screen={settings} />
				{rows.length > 0 ? <SettingRows screen={settings} rows={rows} /> : settings.view && <p className="tone-quiet">{t("mind.set.none")}</p>}
			</Card>
		</>
	);
}

// The tab "Traders" (settings.html): the goods of the Luxury Shop. A switch goes to the server at once, a price with "Save" or Enter,
// "Auto" gives the price back to the server, and it decides everything: its refusal is shown in its words.
import { useId, useState, type KeyboardEvent } from "react";
import { goodName, itemId, priceFits, priceHint, priceKind, priceOrDash, rateLine, tradersHead, type ActionWords, type Line } from "../../authorPages";
import { useWords } from "../../i18n";
import type { Good, WorldAction, WorldScreen } from "../../worldState";
import { About, ResultLine, useActing, usePart, type Acting } from "./shared";

const WORDS: ActionWords = { done: "acted.saved", warning: "acted.savedBut" };
/** world_action.rs PRICE_DIGITS, and a sign too many to see. */
const DIGITS = 11;

type Give = (data: Record<string, unknown> | null) => void;

interface PlaceProps {
	world: WorldScreen;
	give: Give;
}

async function trade(acting: Acting, give: Give, action: WorldAction): Promise<boolean> {
	const { done, data } = await acting.run(action, "author.saving", WORDS);
	if (done) {
		give(data);
	}
	return done;
}

function GoodRow({ good, world, give }: PlaceProps & { good: Good }) {
	const { lang, t } = useWords();
	const acting = useActing(world);
	const [draft, setDraft] = useState<string | null>(null);
	const free = world.ready && world.busy === null;
	const { id, ref } = good;
	const name = goodName(lang, good);
	const own = typeof good.price === "number" ? String(good.price) : "";
	const hint = draft === null ? null : priceHint(lang, draft, ref);
	const maySave = free && draft !== null && priceFits(draft);
	// What the server said stays until the next letter: its refusal counts, not the hint.
	const line: Line | null = acting.line(lang) ?? (hint === null ? null : { text: hint, tone: "tone-attention" });
	const on = good.on === true;

	const act = (action: WorldAction) => trade(acting, give, action);
	// What was typed while the server answered stays.
	const done = () => setDraft((now) => (now === draft ? null : now));
	const save = async () => {
		if (maySave && (await act({ kind: "trader", op: "price", id, price: draft.trim() }))) {
			done();
		}
	};
	const toAuto = async () => {
		if (free && (await act({ kind: "trader", op: "auto", id }))) {
			done();
		}
	};
	const onKey = (event: KeyboardEvent<HTMLInputElement>) => {
		if (event.key === "Enter") {
			event.preventDefault();
			void save();
		} else if (event.key === "Escape" && draft !== null) {
			event.preventDefault();
			setDraft(null);
		}
	};
	return (
		<tr>
			<th scope="row">
				{name}
				<small>id {id}</small>
			</th>
			<td>
				<button
					type="button"
					role="switch"
					className="setting-switch"
					aria-checked={on}
					aria-disabled={!free}
					aria-label={`${t("traders.col.on")}: ${name}`}
					onClick={() => free && void act({ kind: "trader", op: on ? "off" : "on", id })}
				>
					<span className="setting-knob" aria-hidden="true" />
				</button>
			</td>
			<td className="price">
				{priceOrDash(good.live)}
				<small>{priceKind(lang, good)}</small>
			</td>
			<td className="price">{priceOrDash(good.auto)}</td>
			<td className="price">{priceOrDash(ref)}</td>
			<td>
				<span className="setting-line">
					<input
						className="setting-input good-price"
						inputMode="numeric"
						autoComplete="off"
						spellCheck={false}
						maxLength={DIGITS}
						readOnly={!world.ready}
						value={draft ?? own}
						placeholder={t("traders.autoOf", { price: priceOrDash(good.auto) })}
						aria-label={`${t("traders.col.own")}: ${name}`}
						aria-invalid={hint !== null}
						onChange={(event) => {
							const typed = event.currentTarget.value;
							acting.clear();
							setDraft(typed === own ? null : typed);
						}}
						onKeyDown={onKey}
					/>
					<button type="button" className="secondary setting-button" aria-disabled={!maySave} onClick={() => void save()}>
						{t("author.save")}
					</button>
					<button type="button" className="secondary setting-button" aria-disabled={!free} title={t("traders.toAuto.help")} onClick={() => void toAuto()}>
						{t("traders.toAuto")}
					</button>
				</span>
				<ResultLine line={line} className="good-result" />
			</td>
			<td>
				<button
					type="button"
					className="secondary setting-button good-remove"
					aria-disabled={!free}
					aria-label={`${t("traders.col.remove")}: ${name}`}
					onClick={() => free && void act({ kind: "trader", op: "remove", id })}
				>
					{t("traders.col.remove")}
				</button>
			</td>
		</tr>
	);
}

function AddGood({ world, give }: PlaceProps) {
	const { lang, t } = useWords();
	const field = useId();
	const acting = useActing(world);
	const [item, setItem] = useState("");
	const [price, setPrice] = useState("");
	const free = world.ready && world.busy === null;
	const id = itemId(item);
	const badId = item.trim() !== "" && id === null;
	const badPrice = price.trim() === "" ? null : priceHint(lang, price, undefined);
	const mayAdd = free && id !== null && (price.trim() === "" || priceFits(price));
	const problem = badId ? t("traders.add.badId") : badPrice;
	const line: Line | null = acting.line(lang) ?? (problem === null ? null : { text: problem, tone: "tone-attention" });
	const add = async () => {
		if (!mayAdd) {
			return;
		}
		const plain = price.trim();
		if (await trade(acting, give, { kind: "trader", op: "add", id, ...(plain !== "" && { price: plain }) })) {
			setItem((now) => (now === item ? "" : now));
			setPrice((now) => (now === price ? "" : now));
		}
	};
	const input = (name: string, value: string, set: (text: string) => void, wrong: boolean) => (
		<input
			id={`${field}-${name}`}
			className="setting-input"
			inputMode="numeric"
			autoComplete="off"
			spellCheck={false}
			maxLength={DIGITS}
			readOnly={!world.ready}
			value={value}
			aria-invalid={wrong}
			onChange={(event) => {
				acting.clear();
				set(event.currentTarget.value);
			}}
			onKeyDown={(event) => event.key === "Enter" && void add()}
		/>
	);
	return (
		<section className="author-block">
			<h2>{t("traders.add.title")}</h2>
			<div className="author-actions add-good">
				<label htmlFor={`${field}-item`}>{t("traders.add.id")}</label>
				{input("item", item, setItem, badId)}
				<label htmlFor={`${field}-price`}>{t("traders.add.price")}</label>
				{input("price", price, setPrice, badPrice !== null)}
				<button type="button" className="primary author-button" aria-disabled={!mayAdd} onClick={() => void add()}>
					{t("traders.add.button")}
				</button>
			</div>
			<ResultLine line={line} />
		</section>
	);
}

export function Traders({ world }: { world: WorldScreen }) {
	const { lang, t } = useWords();
	const [traders, give] = usePart(world, "traders");
	if (!world.parts) {
		return (
			<>
				<About word="traders.about" />
				<p className="tone-quiet">{t("pane.asleep")}</p>
			</>
		);
	}
	const head = tradersHead(lang, traders);
	const goods = traders?.goods ?? [];
	return (
		<>
			<About word="traders.about" />
			<div className="traders-head" role="status">
				<p className={head.tone}>{head.text}</p>
				{traders && <p className="tone-quiet">{rateLine(lang, traders)}</p>}
				{traders?.error && <p className="tone-error">{t("traders.fileError", { error: traders.error })}</p>}
			</div>
			{traders && (
				<>
					<table className="goods">
						<thead>
							<tr>
								<th scope="col">{t("traders.col.good")}</th>
								<th scope="col">{t("traders.col.on")}</th>
								<th scope="col" className="price">
									{t("traders.col.live")}
								</th>
								<th scope="col" className="price">
									{t("traders.col.auto")}
								</th>
								<th scope="col" className="price">
									{t("traders.col.ref")}
								</th>
								<th scope="col">
									{t("traders.col.own")} · {t("traders.col.result")}
								</th>
								<th scope="col">{t("traders.col.remove")}</th>
							</tr>
						</thead>
						<tbody>
							{goods.map((good) => (
								<GoodRow key={good.id} good={good} world={world} give={give} />
							))}
							{goods.length === 0 && (
								<tr>
									<td colSpan={7} className="tone-quiet">
										{t("traders.empty")}
									</td>
								</tr>
							)}
						</tbody>
					</table>
					<AddGood world={world} give={give} />
				</>
			)}
		</>
	);
}

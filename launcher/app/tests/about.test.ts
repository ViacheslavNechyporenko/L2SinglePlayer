import assert from "node:assert/strict";
import { createHash } from "node:crypto";
import { registerHooks } from "node:module";
import { test } from "node:test";

// The sources import each other without the extension, as Vite does.
registerHooks({
	resolve: (specifier, context, next) => next(/^\.{1,2}\/\w+$/.test(specifier) ? `${specifier}.ts` : specifier, context),
});
const { addressOf, LINKS, PEOPLE, SUPPORT, toCopy } = await import("../src/about.ts");
const { isWordKey } = await import("../src/i18n/index.ts");

test("every link has its word and its address", () => {
	assert.deepEqual(LINKS.map(({ id }) => id), ["project", "guide", "telegram"]);
	for (const { id, url } of LINKS) {
		assert.ok(isWordKey(`about.link.${id}`), id);
		assert.equal(addressOf(id), url);
	}
	assert.equal(addressOf("nothing"), null);
});

const numberOf = (id: string) => toCopy(SUPPORT.find((way) => way.id === id)!.number!);

/** The last digit of a card is made of the others (Luhn). */
function isCard(number: string): boolean {
	const sum = [...number].reverse().reduce((all, digit, at) => {
		const value = Number(digit) * (at % 2 === 0 ? 1 : 2);
		return all + (value > 9 ? value - 9 : value);
	}, 0);
	return /^\d{16}$/.test(number) && sum % 10 === 0;
}

/** The last four bytes of the address are the beginning of the double SHA-256 of the rest. */
function isTronAddress(address: string): boolean {
	const signs = "123456789ABCDEFGHJKLMNPQRSTUVWXYZabcdefghijkmnopqrstuvwxyz";
	if (![...address].every((sign) => signs.includes(sign))) {
		return false;
	}
	const whole = [...address].reduce((sum, sign) => sum * 58n + BigInt(signs.indexOf(sign)), 0n);
	const bytes = Buffer.from(whole.toString(16).padStart(50, "0"), "hex");
	const sha = (data: Buffer) => createHash("sha256").update(data).digest();
	return bytes.length === 25 && bytes[0] === 0x41 && sha(sha(bytes.subarray(0, 21))).subarray(0, 4).equals(bytes.subarray(21));
}

test("the card and the wallet have no slip of a finger", () => {
	const card = numberOf("support-card");
	const wallet = numberOf("support-crypto");
	assert.ok(isCard(card));
	assert.ok(isTronAddress(wallet));
	// One sign changed, two neighbours changed places.
	assert.ok(!isCard(card.replace("8", "9")));
	assert.ok(!isTronAddress(wallet.replace("W", "w")));
	assert.ok(!isTronAddress(wallet.replace("Ga", "aG")));
});

test("the people and the ways to support them are said in both languages", () => {
	for (const { name, role } of PEOPLE) {
		assert.ok(name.trim() && role.ru.trim() && role.en.trim(), name);
	}
	for (const { id, name, note, url, number } of SUPPORT) {
		assert.match(id, /^support-[a-z0-9-]+$/);
		assert.ok(name.ru.trim() && name.en.trim() && note.ru.trim() && note.en.trim(), id);
		assert.ok((url === undefined) !== (number === undefined), `${id}: a page or a number`);
		assert.match(url ?? "https://-", /^https:\/\/\S+$/, id);
	}
	const ids = [...LINKS, ...SUPPORT].map(({ id }) => id);
	assert.equal(new Set(ids).size, ids.length);
});

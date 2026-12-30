// How high the window must be, so that no page scrolls. No DOM and no React here: tests\fit.test.ts runs it.

/**
 * The height to ask the core for, or null: it knows this number already. All heights are in CSS pixels, the pages lie one over
 * another between the parts of the frame.
 */
export function heightToAsk(frame: number[], pages: number[], asked: number | null): number | null {
	const height = Math.ceil(frame.reduce((sum, part) => sum + part, Math.max(...pages)));
	return height === asked ? null : height;
}

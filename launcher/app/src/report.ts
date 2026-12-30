// The report on the bots takes minutes: it has a state of its own, and the checks and the buttons of the world go on meanwhile.
import { useCallback, useRef, useState } from "react";
import type { Core, StepFailure } from "./project";

export interface BotReport {
	running: boolean;
	/** The last one was not made. */
	failure: StepFailure | null;
	make: () => void;
}

export function useReport(core: Core): BotReport {
	const [running, setRunning] = useState(false);
	const [failure, setFailure] = useState<StepFailure | null>(null);
	/** Two quick clicks come before the page is drawn again. */
	const pressed = useRef(false);
	const make = useCallback(async () => {
		if (pressed.current) {
			return;
		}
		pressed.current = true;
		setRunning(true);
		setFailure(null);
		setFailure(await core.report().catch((error: unknown): StepFailure => ({ kind: "failed", details: String(error) })));
		setRunning(false);
		pressed.current = false;
	}, [core]);
	return { running, failure, make };
}

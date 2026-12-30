import { StrictMode } from "react";
import { createRoot } from "react-dom/client";
import { App } from "./App";
import type { Demo } from "./demo";
import "./styles.css";
import "./mind.css";
import "./settings.css";
import "./setup.css";

async function start(): Promise<void> {
	let demo: Demo | undefined;
	if (import.meta.env.DEV) {
		// Invented answers for the look of the pages; the release build has no such file.
		demo = (await import("./demo")).demoFromAddress();
	}
	createRoot(document.getElementById("root")!).render(
		<StrictMode>
			<App {...demo} />
		</StrictMode>,
	);
}

void start();

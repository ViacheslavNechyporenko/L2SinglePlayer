// Invented language models that stayed at work while the world sleeps, and a world that was stopped without the launcher, for demo.ts
// (development only): ?demo=modelsLeft, modelsStuck, noticed, asleepLeft. The button works too: they stop in two seconds, in modelsStuck
// never.
import type { Command, ProjectState, Sleep } from "./project";

export interface ModelsDemo {
	modelsLeft: ProjectState["modelsLeft"];
	sleep?: Partial<Sleep>;
}

const LIST = ["llama-server.exe (5120)", "cmd.exe (4242)"];

export const MODELS_DEMOS: Record<string, ModelsDemo> = {
	modelsLeft: { modelsLeft: { list: LIST, failed: false } },
	/** They were told to stop, and they still work. */
	modelsStuck: { modelsLeft: { list: LIST, failed: true } },
	/** The game server was closed from its window, and the launcher has closed the rest. */
	noticed: { modelsLeft: null, sleep: { noticed: true, outcome: { kind: "asleep", saved: "yes", left: [], unread: [] } } },
	/** The world was put to sleep, and not everything closed. */
	asleepLeft: { modelsLeft: { list: LIST, failed: false }, sleep: { outcome: { kind: "asleep", saved: "yes", left: LIST, unread: ["java.exe (6604)"] } } },
};

/** The state after the button; null - another command. */
export async function demoModels(command: Command, name: string, now: ProjectState): Promise<ProjectState | null> {
	if (command !== "stop_models" || !now.modelsLeft) {
		return null;
	}
	await new Promise((done) => setTimeout(done, 2000));
	if (name === "modelsStuck") {
		return now;
	}
	const { chatModel, memoryModel } = now.running;
	return {
		...now,
		modelsLeft: null,
		running: { ...now.running, chatModel: { ...chatModel, activity: "stopped" }, memoryModel: { ...memoryModel, activity: "stopped" } },
	};
}

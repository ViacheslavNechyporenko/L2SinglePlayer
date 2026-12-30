import { useCallback, useEffect, useState } from "react";
import { invoke, isTauri } from "@tauri-apps/api/core";
import type {
	E1Report,
	E2Report,
	EchoOptions,
	FakeServerOptions,
	LauncherEvent,
	ProcessEntry,
	Snapshot,
	StepOptions,
} from "./events";

type Load =
	| { kind: "loading" }
	| { kind: "ready"; snapshot: Snapshot }
	| { kind: "error"; message: string };

/** Dictionary of the core's message keys (plan 6.3: the core sends keys and arguments, never text). */
const MESSAGES: Record<string, string> = {
	"proc.started": "Запущен процесс #{id} (PID {pid}): {label}; в Job: {inJob}",
	"proc.exited": "Процесс #{id} завершился: {state}, код {exitCode}, метка сохранения: {saveMarker}",
	"proc.spawn_failed": "Не удалось запустить {label}: {error}",
	"stop.refused": "Остановка #{id} отклонена: {reason}",
	"stop.terminated": "Процесс #{id} и его дочерние в Job завершены",
	"stop.shutdown_sent": "Команда остановки отправлена серверу #{id}: ответ {reply}",
	"stop.api_unreachable": "API сервера #{id} не отвечает: {error}",
	"stop.timeout_question": "Сервер #{id} останавливается дольше {seconds} с: ждать или завершить принудительно?",
	"stop.forced_no_save_guarantee": "Сервер #{id} завершён принудительно — сохранение не гарантировано",
	"adopt.checked": "Реестр: {component} PID {pid} — {ownership}",
	"adopt.unmanaged_no_stop": "Запущен не этим лаунчером: остановки нет",
	"registry.save_failed": "Реестр не записан: {error}",
	"registry.unreadable": "Реестр не читается: {error}",
	"job.server_inherits_outer_job":
		"Лаунчер запущен из среды, которая завершит сервер вместе с собой (внешний Job без breakaway)",
	"quit.started": "Завершение: остановка мира, затем расходные процессы",
	"quit.server_stopped": "Сервер #{id} остановлен; метка сохранения: {saveMarker}",
	"quit.server_not_stopped": "Сервер #{id} не остановлен командой",
	"quit.job_terminated": "Job расходных процессов закрыт ({processes})",
	"window.hidden": "Окно скрыто",
	"window.destroyed_webview": "Окно скрыто, WebView уничтожен",
	"window.recreated": "Окно создано заново",
	"window.recreate_failed": "Окно не создано: {error}",
	"window.hidden_to_tray": "Крестик при запущенном мире: окно в трее (первый раз: {firstTime})",
	"tray.menu": "Трей: пункт {item}",
	"world.not_running": "Мир не запущен: останавливать нечего",
	"e1.started": "E1: начат прогон, {runs} запусков каждого вида",
	"e1.finished": "E1: {runs} запусков, консольных окон нашего дерева {consoleInTree}, видимых {shownInTree}",
	"e2.finished": "E2: пройдено {passed} из {checks}",
	"events.bad_line": "Процесс #{id}: битая строка события ({error})",
	"step.started": "Шаг начат, фаз: {phases}",
	"step.need_input": "Шаг просит ввод",
	"step.done": "Шаг выполнен",
	"step.failed": "Шаг провален",
};

function argText(value: unknown): string {
	if (value === null || value === undefined) return "—";
	if (typeof value === "object") return JSON.stringify(value);
	return String(value);
}

function messageOf(event: LauncherEvent): string {
	const key = event.messageKey ?? "";
	const template = MESSAGES[key] ?? (key.startsWith("step.phase") ? "Фаза шага" : key);
	const args: Record<string, unknown> = { ...(event.args ?? {}), component: event.componentId };
	return template.replace(/\{(\w+)\}/g, (_, name: string) => argText(args[name]));
}

function eventDetails(event: LauncherEvent): string {
	switch (event.type) {
		case "phase":
			return `${event.phase} / ${event.phases}`;
		case "progress":
			return `${event.done} / ${event.total} ${event.unit}`;
		case "log":
			return event.level;
		case "need":
			return "нужно действие";
		case "result":
			return event.errorCode ? `${event.state} (${event.errorCode})` : event.state;
	}
}

async function call(command: string, args?: Record<string, unknown>): Promise<string | null> {
	try {
		await invoke(command, args);
		return null;
	} catch (err) {
		return `${command}: ${String(err)}`;
	}
}

function ProcessTable({ processes, act }: { processes: ProcessEntry[]; act: (c: string, a?: Record<string, unknown>) => void }) {
	return (
		<table>
			<thead>
				<tr>
					<th>#</th>
					<th>Компонент</th>
					<th>PID</th>
					<th>Что</th>
					<th>Job</th>
					<th>Принадлежность</th>
					<th>Состояние</th>
					<th>Строк out / err</th>
					<th>Сохранение</th>
					<th>Действие</th>
				</tr>
			</thead>
			<tbody>
				{processes.length === 0 ? (
					<tr>
						<td colSpan={10} className="empty">
							Процессов нет
						</td>
					</tr>
				) : (
					processes.map((p) => (
						<tr key={p.id}>
							<td>{p.id}</td>
							<td>{p.component}</td>
							<td>{p.pid}</td>
							<td className="path" title={p.image}>
								{p.label}
							</td>
							<td>{p.job}</td>
							<td>{p.ownership}</td>
							<td>
								{p.state}
								{p.exitCode !== null ? ` (код ${p.exitCode})` : ""}
							</td>
							<td>
								{p.stdoutLines} / {p.stderrLines} ({p.encoding})
							</td>
							<td>
								{p.saved === null ? "—" : p.saved ? "метка есть" : "НЕТ метки — сохранение не гарантировано"}
							</td>
							<td>
								{p.stopQuestion ? (
									<span className="question">
										Остановка затянулась.{" "}
										<button type="button" onClick={() => act("answer_stop", { id: p.id, force: false })}>
											Ждать
										</button>{" "}
										<button type="button" onClick={() => act("answer_stop", { id: p.id, force: true })}>
											Завершить принудительно
										</button>
									</span>
								) : p.canStop ? (
									<button type="button" onClick={() => act("stop_process", { id: p.id })}>
										Остановить
									</button>
								) : p.note ? (
									MESSAGES[p.note] ?? p.note
								) : (
									"—"
								)}
							</td>
						</tr>
					))
				)}
			</tbody>
		</table>
	);
}

function E1View({ report }: { report: E1Report | null }) {
	if (!report) return <p className="note">Прогон E1 ещё не запускался.</p>;
	const w = report.windows;
	const verdict = report.running
		? `идёт: ${report.done} из ${report.total}`
		: report.error
			? `не выполнен: ${report.error}`
			: w.consoleInTree === 0 && w.shownInTree === 0
				? "консольных и видимых окон у нашего дерева не найдено"
				: "НАЙДЕНЫ окна у нашего дерева — см. образцы";
	return (
		<>
			<p>
				Итог: {verdict}. Окон нашего дерева: создано {w.createdInTree}, событий показа {w.showEventsInTree}, видимых{" "}
				{w.shownInTree}, консольных {w.consoleInTree}; консольных у любых процессов за прогон {w.consoleAny}; исчезли до
				проверки {w.vanished}.
			</p>
			<table>
				<thead>
					<tr>
						<th>Вид</th>
						<th>Запусков</th>
						<th>Успешно</th>
						<th>Сбоев</th>
						<th>Среднее, мс</th>
						<th>Команда</th>
						<th>Последний сбой</th>
					</tr>
				</thead>
				<tbody>
					{report.kinds.map((k) => (
						<tr key={k.kind}>
							<td>{k.kind}</td>
							<td>{k.runs}</td>
							<td>{k.ok}</td>
							<td>{k.failed}</td>
							<td>{k.runs > 0 ? Math.round(k.totalMs / k.runs) : "—"}</td>
							<td className="path">{k.command}</td>
							<td>{k.lastError ?? "—"}</td>
						</tr>
					))}
				</tbody>
			</table>
			{w.samples.length > 0 && (
				<p className="note">
					Образцы окон: {w.samples.map((s) => `${s.event} PID ${s.pid} ${s.class}${s.visible ? " (видимое)" : ""}${s.inTree ? "" : " (чужое)"}`).join("; ")}
				</p>
			)}
		</>
	);
}

function E2View({ report }: { report: E2Report | null }) {
	if (!report) return <p className="note">Проверка E2 ещё не запускалась.</p>;
	return (
		<>
			<p>
				{report.running ? "Идёт…" : `Готово: ${report.checks.filter((c) => c.ok).length} из ${report.checks.length}`}; кодовая
				страница OEM: {report.oemCodepage}
			</p>
			<table>
				<thead>
					<tr>
						<th>Проверка</th>
						<th>Итог</th>
						<th>Ожидалось</th>
						<th>Получено</th>
					</tr>
				</thead>
				<tbody>
					{report.checks.map((c) => (
						<tr key={c.name}>
							<td>{c.name}</td>
							<td>{c.ok ? "OK" : "НЕТ"}</td>
							<td>{c.expected}</td>
							<td className="path">{c.actual}</td>
						</tr>
					))}
				</tbody>
			</table>
		</>
	);
}

function EventLog({ events }: { events: LauncherEvent[] }) {
	const last = events.slice(-120).reverse();
	return (
		<table>
			<thead>
				<tr>
					<th>Время</th>
					<th>Операция</th>
					<th>Компонент</th>
					<th>Тип</th>
					<th>Подробности</th>
					<th>Сообщение</th>
				</tr>
			</thead>
			<tbody>
				{last.length === 0 ? (
					<tr>
						<td colSpan={6} className="empty">
							Событий нет
						</td>
					</tr>
				) : (
					last.map((e, i) => (
						<tr key={`${e.ts}-${i}`} className={e.type === "need" ? "question" : undefined}>
							<td>{e.ts}</td>
							<td>{e.operationId}</td>
							<td>{e.componentId}</td>
							<td>{e.type}</td>
							<td>{eventDetails(e)}</td>
							<td>{messageOf(e)}</td>
						</tr>
					))
				)}
			</tbody>
		</table>
	);
}

const ECHO: EchoOptions = { lines: 5, child: false, hang: false };
const FAKE: FakeServerOptions = { gui: false, hangSave: false, saveMs: 5000 };
const STEP: StepOptions = { phases: 3, askInput: false, exitCode: 0, fail: false, cyrillic: false };

export default function App() {
	const [load, setLoad] = useState<Load>({ kind: "loading" });
	const [actionError, setActionError] = useState<string | null>(null);
	const [runs, setRuns] = useState(50);
	const [swing, setSwing] = useState(false);
	const [tailOf, setTailOf] = useState<number | null>(null);

	// The page keeps no process state of its own: every render comes from the core snapshot (E4).
	const refresh = useCallback(async () => {
		if (!isTauri()) {
			setLoad({ kind: "error", message: "Страница открыта не в окне Tauri: ядра нет, снимок недоступен." });
			return;
		}
		try {
			const snapshot = await invoke<Snapshot>("snapshot");
			setLoad({ kind: "ready", snapshot });
		} catch (err) {
			setLoad({ kind: "error", message: `Команда snapshot не выполнена: ${String(err)}` });
		}
	}, []);

	const act = useCallback(
		(command: string, args?: Record<string, unknown>) => {
			void call(command, args).then((error) => {
				setActionError(error);
				void refresh();
			});
		},
		[refresh],
	);

	useEffect(() => {
		void refresh();
		const timer = window.setInterval(() => void refresh(), 1000);
		return () => window.clearInterval(timer);
	}, [refresh]);

	if (load.kind !== "ready") {
		return (
			<main>
				<h1>L2SinglePlayer — прототип лаунчера</h1>
				<p className={load.kind === "error" ? "error" : undefined}>
					{load.kind === "error" ? load.message : "Запрос снимка у ядра…"}
				</p>
			</main>
		);
	}
	const s = load.snapshot;
	const job = s.job;
	const shownTail = s.processes.find((p) => p.id === tailOf) ?? s.processes[s.processes.length - 1];

	return (
		<main>
			<header>
				<h1>L2SinglePlayer — прототип лаунчера</h1>
				<p className="note">
					Стенд механизмов процессов (план лаунчера, раздел 5). Корень: {s.root}; прототип: {s.proto}; PID лаунчера{" "}
					{s.launcherPid}; окно: {s.windowMode}; мир {s.worldRunning ? "запущен" : "не запущен"}
					{s.quitting ? "; идёт завершение" : ""}.
				</p>
				{actionError && <p className="error">{actionError}</p>}
				{s.watchError && <p className="error">Детектор окон не работает: {s.watchError}</p>}
			</header>

			<section>
				<h2>E1 — нет окон</h2>
				<p>
					Запусков каждого вида:{" "}
					<input type="number" min={1} max={200} value={runs} onChange={(e) => setRuns(Number(e.target.value))} />{" "}
					<label>
						<input type="checkbox" checked={swing} onChange={(e) => setSwing(e.target.checked)} /> FakeServer с окном Swing
					</label>{" "}
					<button type="button" disabled={s.e1?.running} onClick={() => act("run_e1", { runs, fakeServerGui: swing })}>
						Прогон E1
					</button>
				</p>
				<E1View report={s.e1} />
			</section>

			<section>
				<h2>E2 — stdout / stderr</h2>
				<button type="button" disabled={s.e2?.running} onClick={() => act("run_e2")}>
					Проверка E2
				</button>
				<E2View report={s.e2} />
			</section>

			<section>
				<h2>Процессы (E5, E6)</h2>
				<p className="buttons">
					<button type="button" onClick={() => act("start_echo", { options: ECHO })}>
						echo
					</button>
					<button type="button" onClick={() => act("start_echo", { options: { ...ECHO, child: true, hang: true } })}>
						echo + дочерний, висит
					</button>
					<button type="button" onClick={() => act("start_fake_server", { options: FAKE })}>
						FakeServer
					</button>
					<button type="button" onClick={() => act("start_fake_server", { options: { ...FAKE, gui: true } })}>
						FakeServer с окном Swing
					</button>
					<button type="button" onClick={() => act("start_fake_server", { options: { ...FAKE, hangSave: true } })}>
						FakeServer, сохранение зависает
					</button>
					<button type="button" onClick={() => act("start_step", { options: STEP })}>
						step.ps1
					</button>
					<button type="button" onClick={() => act("start_step", { options: { ...STEP, askInput: true } })}>
						step.ps1 с вводом
					</button>
					<button type="button" onClick={() => act("start_step", { options: { ...STEP, fail: true, exitCode: 3 } })}>
						step.ps1 провал, код 3
					</button>
					<button type="button" onClick={() => act("start_step", { options: { ...STEP, cyrillic: true } })}>
						step.ps1 кириллица
					</button>
				</p>
				<ProcessTable processes={s.processes} act={act} />
				<p className="note">
					E6: лаунчер {job.launcherInJob === null ? "—" : job.launcherInJob ? "внутри чужого Job" : "не в Job"}
					{job.outerLimitFlags !== null ? ` (LimitFlags 0x${job.outerLimitFlags.toString(16)})` : ""}; сервер запускается:{" "}
					{job.serverPlan ?? "—"}; Job расходных процессов: {job.expendableJob ? "есть" : "нет"}
					{job.error ? `; ошибка: ${job.error}` : ""}.
				</p>
			</section>

			<section>
				<h2>Окно и выход (E4, E5)</h2>
				<p className="buttons">
					<button type="button" onClick={() => act("hide_window", { destroy: false })}>
						Скрыть в трей
					</button>
					<button type="button" onClick={() => act("hide_window", { destroy: true })}>
						Скрыть с уничтожением WebView
					</button>
					<button type="button" disabled={s.quitting} onClick={() => act("quit_launcher")}>
						Завершить и выйти
					</button>
				</p>
			</section>

			<section>
				<h2>Хвост вывода</h2>
				{s.processes.length === 0 ? (
					<p className="note">Процессов нет.</p>
				) : (
					<>
						<select value={shownTail?.id ?? ""} onChange={(e) => setTailOf(Number(e.target.value))}>
							{s.processes.map((p) => (
								<option key={p.id} value={p.id}>
									#{p.id} {p.label}
								</option>
							))}
						</select>
						<pre>{shownTail ? shownTail.tail.join("\n") || "(пусто)" : ""}</pre>
					</>
				)}
			</section>

			<section>
				<h2>Журнал событий</h2>
				<EventLog events={s.events} />
			</section>
		</main>
	);
}

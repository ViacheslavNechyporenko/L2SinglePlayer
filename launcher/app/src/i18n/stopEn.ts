import type { stopRu } from "./stopRu";

export const stopEn: Record<keyof typeof stopRu, string> = {
	"stop.go": "Stop the download",
	"stop.goes": "Stopping…",
	"stop.locked": "What is downloaded is being put in place: only a download can be stopped.",
	"stop.failed": "The download did not stop and goes on. Try again.",
	"setup.stopped.title": "The download is stopped",
	"setup.stopped.kept": "What is downloaded is kept: the download will go on from the same place when you press “Continue the download”.",
	"setup.stopped.over": "What is downloaded is kept, and there is nothing left to download.",
	"setup.continueLoad": "Continue the download",
	"close.voice.title": "The voice is still being installed",
	"close.voice": "The voice is being downloaded: without the launcher the download will finish by itself.",
	"close.more": "Without the launcher only what is being downloaded now will be finished, the rest will not. To get it as well, open the launcher again: if the download does not go on by itself, press “Continue”.",
	"close.stops": "The download is being stopped. What is downloaded is kept, and you can go on at any time.",
	"close.goesOn": "Finish without the launcher",
	"close.stop": "Stop and close",
	"close.stopLoad": "Stop the download and close",
};

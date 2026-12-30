import { defineConfig } from "vite";
import react from "@vitejs/plugin-react";

// Dev server address must match build.devUrl in src-tauri/tauri.conf.json.
export default defineConfig({
	plugins: [react()],
	clearScreen: false,
	server: {
		port: 1420,
		strictPort: true,
		watch: {
			ignored: ["**/src-tauri/**", "**/fixtures/**", "**/.cache/**"],
		},
	},
	build: {
		outDir: "dist",
		emptyOutDir: true,
	},
});

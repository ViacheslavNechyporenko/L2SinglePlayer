// Line icons of the launcher, 24 x 24, drawn with the colour of the text. They are decoration: the words are always next to them.
import type { ReactNode } from "react";

const SHAPES = {
	home: <path d="M3 11.5 12 4l9 7.5M5.5 9.7V20h13V9.7M10 20v-6h4v6" />,
	world: <path d="M4 20V9l2-3 2 3v3h2V7l2-4 2 4v5h2V9l2-3 2 3v11zM10.5 20v-3.5a1.5 1.5 0 0 1 3 0V20" />,
	mind: <path d="M12 5a3 3 0 0 0-5.6-1.2A3.2 3.2 0 0 0 4.3 9 3.6 3.6 0 0 0 5 15.2 3.4 3.4 0 0 0 12 17zm0 0a3 3 0 0 1 5.6-1.2A3.2 3.2 0 0 1 19.7 9a3.6 3.6 0 0 1-.7 6.2A3.4 3.4 0 0 1 12 17zm0 12v4M8 9.5c1.500 0 2 .8 2 2M16 9.500c-1.500 0-2 .8-2 2" />,
	saves: (
		<>
			<ellipse cx="12" cy="5.500" rx="7.500" ry="2.500" />
			<path d="M4.500 5.500v13c0 1.400 3.400 2.500 7.500 2.500s7.500-1.100 7.500-2.500v-13M4.500 10c0 1.400 3.400 2.500 7.500 2.500s7.500-1.100 7.500-2.500M4.500 14.300c0 1.400 3.400 2.500 7.500 2.500s7.500-1.100 7.500-2.500" />
		</>
	),
	settings: (
		<>
			<circle cx="12" cy="12" r="3" />
			<path d="M10.300 3h3.400l.5 2.600 1.700 1 2.500-.9 1.700 3-2 1.700v2l2 1.700-1.700 3-2.500-.9-1.700 1-.5 2.800h-3.400l-.5-2.800-1.700-1-2.500.9-1.700-3 2-1.700v-2l-2-1.700 1.700-3 2.500.9 1.700-1z" />
		</>
	),
	diagnostics: <path d="M2.500 12.500H7l2-6 4 12 2.500-8 1.500 2h4.500" />,
	minimize: <path d="M6 12h12" />,
	maximize: <path d="M6.500 6.500h11v11h-11z" />,
	restore: <path d="M6 9h9v9H6zM9 9V6h9v9h-3" />,
	close: <path d="m6.500 6.500 11 11m0-11-11 11" />,
	ok: (
		<>
			<circle cx="12" cy="12" r="9" />
			<path d="m8 12.300 2.800 2.800L16 9.500" />
		</>
	),
	attention: <path d="M12 4 2.800 20h18.400zM12 10v4.500m0 2.600v.1" />,
	missing: (
		<>
			<circle cx="12" cy="12" r="9" />
			<path d="m9 9 6 6m0-6-6 6" />
		</>
	),
	quiet: (
		<>
			<circle cx="12" cy="12" r="9" />
			<path d="M8 12h8" />
		</>
	),
	unknown: (
		<>
			<circle cx="12" cy="12" r="9" />
			<path d="M9.500 9.700a2.500 2.500 0 1 1 3.700 2.200c-.8.4-1.200.9-1.200 1.800m0 2.800v.1" />
		</>
	),
	checking: <path d="M12 3a9 9 0 1 1-8.500 6" />,
	again: <path d="M19.500 12a7.500 7.500 0 1 1-2.300-5.400M19.500 3.500V8H15" />,
	report: <path d="M6 3h8.500L18 6.500V21H6zM14 3v4h4M9 12h6M9 15.500h6" />,
	install: <path d="M12 3.500V14m0 0 4-4m-4 4-4-4M4 14.500V20h16v-5.500" />,
	folder: <path d="M3 6h6l2 2.500h10V19H3z" />,
	voice: <path d="M12 3a3 3 0 0 0-3 3v5a3 3 0 0 0 6 0V6a3 3 0 0 0-3-3zM5.500 11a6.500 6.500 0 0 0 13 0M12 17.500V21M8.500 21h7" />,
	admin: <path d="M12 3a4 4 0 1 0 0 8 4 4 0 0 0 0-8zM4.500 21v-2a5 5 0 0 1 5-5h5a5 5 0 0 1 5 5v2" />,
	about: (
		<>
			<circle cx="12" cy="12" r="9" />
			<path d="M12 11v5.500m0-9v.1" />
		</>
	),
	support: <path d="M12 20s-7.500-4.600-7.500-10.200A4.200 4.200 0 0 1 12 7.300a4.200 4.200 0 0 1 7.500 2.500C19.500 15.400 12 20 12 20z" />,
	lock: <path d="M6 11h12v9H6zM8.500 11V8a3.500 3.500 0 0 1 7 0v3" />,
} satisfies Record<string, ReactNode>;

export type IconName = keyof typeof SHAPES;

export function Icon({ name, size = 22 }: { name: IconName; size?: number }) {
	return (
		<svg className={`icon icon-${name}`} viewBox="0 0 24 24" width={size} height={size} aria-hidden="true" focusable="false">
			{SHAPES[name]}
		</svg>
	);
}

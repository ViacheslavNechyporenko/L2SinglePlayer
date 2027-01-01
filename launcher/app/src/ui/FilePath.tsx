import { Fragment } from "react";

/** A path that breaks only after its separators. */
export function FilePath({ path }: { path: string }) {
	return (
		<span className="path">
			{path.split(/(?<=\\)/).map((part, index) => (
				<Fragment key={index}>
					{part}
					<wbr />
				</Fragment>
			))}
		</span>
	);
}

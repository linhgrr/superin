import { Mascot, type MascotPose } from "./Mascot";

/** The shared empty / first-run / full-screen-error layout (Components.kt). Art stays <= 120: the sources are small. */
export function IllustratedState({ pose, title, body, action }: {
  pose: MascotPose;
  title: string;
  body?: string;
  action?: { label: string; onClick: () => void };
}) {
  return (
    <div className="flex flex-col items-center p-4 text-center">
      <Mascot pose={pose} size={120} />
      <h2 className="mt-4 text-title-large text-label">{title}</h2>
      {body && <p className="mt-2 text-body-medium text-label2">{body}</p>}
      {action && (
        <button
          type="button"
          onClick={action.onClick}
          className="mt-4 rounded-full bg-tint px-6 py-3 text-label-large text-grouped"
        >
          {action.label}
        </button>
      )}
    </div>
  );
}

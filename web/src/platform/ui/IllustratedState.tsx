import { Mascot, type MascotPose } from "./Mascot";

/** The shared empty / first-run / full-screen-error layout (Components.kt). The full illustration is reserved for empty lists. */
export function IllustratedState({ pose, title, body, action }: {
  pose: MascotPose;
  title: string;
  body?: string;
  action?: { label: string; onClick: () => void };
}) {
  return (
    <div className="empty-state mx-auto flex max-w-[440px] flex-col items-center px-6 py-8 text-center">
      <div className="empty-illustration relative flex">
        <Mascot pose={pose} size={176} />
      </div>
      <h2 className="mt-4 text-title-large text-label">{title}</h2>
      {body && <p className="mt-2 text-body-medium text-label2">{body}</p>}
      {action && (
        <button
          type="button"
          onClick={action.onClick}
          className="primary-action mt-5"
        >
          {action.label}
        </button>
      )}
    </div>
  );
}

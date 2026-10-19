"use client";
import { useT } from "@/platform/i18n";
import { ConfirmDialog } from "@/platform/ui/Dialog";

/** Asks before removing an app; shared by the My apps row and the detail sheet (UninstallConfirmDialog.kt). */
export function UninstallConfirm({ open, appName, onConfirm, onCancel }: {
  open: boolean;
  appName: string;
  onConfirm(): void;
  onCancel(): void;
}) {
  const { t } = useT();
  return (
    <ConfirmDialog
      open={open}
      title={t("apps_uninstall_title", appName)}
      // True, not reassurance: the server's uninstall drops only the install row, never the app's data.
      body={t("apps_uninstall_body")}
      confirmLabel={t("action_uninstall")}
      cancelLabel={t("action_cancel")}
      destructive
      onConfirm={onConfirm}
      onCancel={onCancel}
    />
  );
}

import Link from "next/link";
import type { AccountSettingsFrameProps } from "../model/accountSettingsFrameContext";
import { WorkspaceShell } from "@/shared/components/WorkspaceShell";
import { Icon } from "@/shared/components/ui/Icon";
import { workspaceHomeHref } from "@/shared/model/workspaceLinks";

const dashboardStyle =
  "flex w-fit items-center gap-2 text-body-xs-relaxed text-muted-foreground no-underline";
const settingsStyle =
  "block rounded-md bg-background p-3 text-label-sm text-foreground no-underline";

export function AccountSettingsFrame({
  children,
  name,
  disabled,
  hideNavigation,
  onNavigate,
}: AccountSettingsFrameProps) {
  const dashboard = (
    <>
      <Icon name="back" size="sm" /> Dashboard
    </>
  );
  return (
    <WorkspaceShell
      title="Account"
      onNavigate={onNavigate}
      headerAction={name}
      navigation={
        !hideNavigation &&
        (disabled ? (
          <span role="link" aria-disabled="true" className={dashboardStyle}>
            {dashboard}
          </span>
        ) : (
          <Link
            href={workspaceHomeHref}
            onNavigate={onNavigate}
            className={`${dashboardStyle} hover:underline`}
          >
            {dashboard}
          </Link>
        ))
      }
      footer={
        !hideNavigation &&
        (disabled ? (
          <span
            role="link"
            aria-disabled="true"
            aria-current="page"
            className={settingsStyle}
          >
            Account settings
          </span>
        ) : (
          <Link
            href="/account/settings"
            aria-current="page"
            className={settingsStyle}
          >
            Account settings
          </Link>
        ))
      }
    >
      {children}
    </WorkspaceShell>
  );
}

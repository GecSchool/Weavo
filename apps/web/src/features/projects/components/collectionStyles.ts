import { buttonClasses } from "@/shared/components/ui/Button";

export const dashboardOverviewLayout = "grid gap-8 lg:gap-12";

export const linkStyle = buttonClasses({
  variant: "outline",
  className: "no-underline w-fit",
});
const linkTextStyle =
  "w-fit text-foreground underline-offset-4 hover:underline";
export const textLink = `${linkTextStyle} text-label-sm`;
export const compactTextLink = buttonClasses({
  variant: "ghost",
  size: "sm",
  className: "w-fit no-underline",
});

import type { ComponentProps } from "react";
import { classes } from "./classNames";

const styles = {
  checkbox:
    "[font-family:inherit] [font-size:inherit] [font-weight:inherit] [line-height:inherit] focus-visible:control-focus disabled:[opacity:0.5] disabled:cursor-not-allowed [width:var(--size-control-indicator)] [height:var(--size-control-indicator)] [accent-color:var(--color-neutral-205)] appearance-none [display:inline-grid] [place-content:center] [flex:none] m-0 [border:var(--border-width-ui)_solid_var(--color-border)] rounded-sm bg-background cursor-pointer checked:border-neutral-205 checked:bg-primary forced-colors:appearance-auto",
  mark: "before:content-[''] before:h-1.75 before:w-2.75 before:-translate-y-0.75 before:-rotate-45 before:border-0 before:border-b-(length:--border-width-emphasis) before:border-l-(length:--border-width-emphasis) before:border-solid before:border-neutral-white before:opacity-0 before:scale-75 checked:before:opacity-100 checked:before:scale-100 motion-safe:before:transition-[opacity,scale] motion-safe:before:duration-(--duration-ui-fast) motion-safe:before:ease-out forced-colors:before:content-none",
};

export function Checkbox({
  className,
  ...props
}: Omit<ComponentProps<"input">, "type">) {
  return (
    <input
      type="checkbox"
      className={classes(styles.checkbox, styles.mark, className)}
      {...props}
    />
  );
}

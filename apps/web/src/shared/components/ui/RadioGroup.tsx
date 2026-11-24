"use client";

import type { ComponentProps, ReactNode } from "react";
import { twMerge } from "tailwind-merge";

type RadioOption = { value: string; label: ReactNode; disabled?: boolean };
type RadioGroupProps = Omit<ComponentProps<"fieldset">, "onChange"> & {
  name: string;
  legend: ReactNode;
  options: readonly RadioOption[];
  layout?: "stacked" | "inline";
  value?: string;
  defaultValue?: string;
  onValueChange?: (value: string) => void;
  required?: boolean;
};

export function RadioGroup({
  name,
  legend,
  options,
  layout = "stacked",
  value,
  defaultValue,
  onValueChange,
  required,
  className,
  ...props
}: RadioGroupProps) {
  return (
    <fieldset
      className={twMerge(
        "m-0 grid gap-2 border-0 p-0 font-ui text-foreground",
        className,
      )}
      {...props}
    >
      <legend
        className={twMerge(
          "mb-2 p-0 font-medium",
          layout === "inline"
            ? "text-body-xs leading-body-xs text-muted-foreground"
            : "text-body-sm leading-body-sm",
        )}
      >
        {legend}
      </legend>
      <div
        className={
          layout === "inline" ? "flex flex-wrap gap-x-4 gap-y-2" : "grid gap-2"
        }
      >
        {options.map((option) => (
          <label
            key={option.value}
            className={twMerge(
              "inline-flex items-center has-[:disabled]:opacity-50",
              layout === "inline"
                ? "gap-1 text-body-xs leading-body-xs"
                : "gap-2 text-body-sm leading-body-sm",
            )}
          >
            <input
              type="radio"
              name={name}
              value={option.value}
              checked={value === undefined ? undefined : value === option.value}
              defaultChecked={
                value === undefined ? defaultValue === option.value : undefined
              }
              disabled={option.disabled}
              required={required}
              onChange={(event) => onValueChange?.(event.currentTarget.value)}
              className={twMerge(
                "m-0 inline-grid size-5 shrink-0 appearance-none place-content-center rounded-full border border-solid border-border bg-background cursor-pointer before:size-2 before:rounded-full before:bg-primary before:content-[''] before:scale-0 checked:border-primary checked:before:scale-100 focus-visible:outline focus-visible:outline-1 focus-visible:outline-ring disabled:cursor-not-allowed",
                layout === "inline" && "size-4",
              )}
            />
            {option.label}
          </label>
        ))}
      </div>
    </fieldset>
  );
}

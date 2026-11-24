import type { ComponentProps } from "react";
import { classes } from "./classNames";

const plain = "w-full border-collapse text-left text-body-sm";

const styles = {
  default:
    "[width:100%] border-collapse text-foreground text-[length:var(--text-body-sm)] [line-height:var(--leading-body-sm)] text-left [&_th]:[height:var(--size-table-row-height)] [&_th]:p-2 [&_td]:[height:var(--size-table-row-height)] [&_td]:p-2 [&_th]:text-muted-foreground [&_th]:font-medium [&_tr[data-state='selected']]:bg-secondary [&_caption]:[caption-side:bottom] [&_caption]:text-muted-foreground [&_caption]:p-2 font-ui",
  plain,
  lined: `${plain} [&_th]:font-medium [&_th]:py-3 [&_td]:py-5 [&_td]:pr-4 [&_tbody_tr]:border-0 [&_tbody_tr]:border-t [&_tbody_tr]:border-solid [&_tbody_tr]:border-border`,
};

type TableProps = ComponentProps<"table"> & {
  variant?: keyof typeof styles;
  containerProps?: ComponentProps<"div">;
};

export function Table({
  variant = "default",
  containerProps,
  className,
  ...props
}: TableProps) {
  const { className: containerClassName, ...container } = containerProps ?? {};
  return (
    <div
      {...container}
      className={classes(
        "overflow-x-auto",
        variant === "default" && "w-full",
        containerClassName,
      )}
    >
      <table className={classes(styles[variant], className)} {...props} />
    </div>
  );
}

export function TableHeader(props: ComponentProps<"thead">) {
  return <thead {...props} />;
}

export function TableBody(props: ComponentProps<"tbody">) {
  return <tbody {...props} />;
}

export function TableRow(props: ComponentProps<"tr">) {
  return <tr {...props} />;
}

export function TableHead(props: ComponentProps<"th">) {
  return <th scope="col" {...props} />;
}

export function TableCell(props: ComponentProps<"td">) {
  return <td {...props} />;
}

export function TableCaption(props: ComponentProps<"caption">) {
  return <caption {...props} />;
}

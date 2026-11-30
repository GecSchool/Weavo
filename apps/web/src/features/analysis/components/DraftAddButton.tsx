import { Button, type ButtonProps } from "@/shared/components/ui/Button";

type DraftAddButtonProps = Omit<
  ButtonProps,
  "variant" | "size" | "children"
> & {
  children: string;
};

export function DraftAddButton({ children, ...props }: DraftAddButtonProps) {
  return (
    <Button variant="ghost" size="sm" {...props}>
      {"+ " + children}
    </Button>
  );
}

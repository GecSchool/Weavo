import type { ComponentProps } from "react";
import { Button } from "@/shared/components/ui/Button";
import { VerificationCode } from "./VerificationCode";

export function VerificationCodeFields({
  onResend,
  ...code
}: ComponentProps<typeof VerificationCode> & { onResend: () => void }) {
  return (
    <div className="grid gap-2">
      <VerificationCode {...code} />
      <Button
        variant="link"
        className="h-auto justify-self-start px-0 disabled:[opacity:1]"
        disabled={code.readOnly}
        onClick={onResend}
      >
        Resend code
      </Button>
    </div>
  );
}

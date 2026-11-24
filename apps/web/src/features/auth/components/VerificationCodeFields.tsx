import { Button } from "@/shared/components/ui/Button";
import { useVerification } from "../model/useVerification";
import { VerificationCode } from "./VerificationCode";
export function VerificationCodeFields({
  form,
}: {
  form: ReturnType<typeof useVerification>;
}) {
  const { pending, setField, values, error, mustResend, resend, notice } = form;
  return (
    <div className="grid justify-items-start gap-3">
      <div className="w-full">
        <VerificationCode
          value={values.code}
          onChange={(code) => setField("code", code)}
          disabled={pending || mustResend}
          error={error?.field === "code" ? error.text : undefined}
        />
      </div>
      <Button
        variant="link"
        className="h-auto px-0"
        disabled={pending}
        onClick={() => void resend()}
      >
        Resend code
      </Button>
      {notice && (
        <p className="m-0 text-body-xs text-muted-foreground" role="status">
          {notice}
        </p>
      )}
    </div>
  );
}

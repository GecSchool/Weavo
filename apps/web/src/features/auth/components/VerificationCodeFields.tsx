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
    <div className="grid gap-2">
      <VerificationCode
        value={values.code}
        onChange={(code) => setField("code", code)}
        disabled={mustResend}
        readOnly={pending}
        error={error?.field === "code" ? error.text : undefined}
        requestError={error && !error.field ? error.text : undefined}
        notice={notice}
      />
      <Button
        variant="link"
        className="h-auto justify-self-start px-0 disabled:[opacity:1]"
        disabled={pending}
        onClick={() => void resend()}
      >
        Resend code
      </Button>
    </div>
  );
}

import Link from "next/link";
import { VerificationFlow } from "@/features/auth/components/VerificationFlow";

export default function ResetPasswordPage() {
  return (
    <VerificationFlow purpose="reset">
      Remember your password?{" "}
      <Link
        className="text-muted-foreground no-underline hover:underline"
        href="/login"
      >
        Sign in
      </Link>
    </VerificationFlow>
  );
}

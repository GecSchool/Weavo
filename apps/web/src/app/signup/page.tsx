import Link from "next/link";
import { VerificationFlow } from "@/features/auth/components/VerificationFlow";

export default function SignUpPage() {
  return (
    <VerificationFlow purpose="signup">
      Already have an account?{" "}
      <Link
        className="text-muted-foreground no-underline hover:underline"
        href="/login"
      >
        Sign in
      </Link>
    </VerificationFlow>
  );
}

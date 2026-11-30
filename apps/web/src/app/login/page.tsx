import Link from "next/link";
import { SignIn } from "@/features/auth/components/SignIn";
import { signInDestination } from "@/features/auth/model/signInDestination";

export default async function LoginPage({
  searchParams,
}: {
  searchParams: Promise<{ next?: string | string[] }>;
}) {
  return (
    <SignIn
      next={signInDestination((await searchParams).next)}
      title="Welcome back"
      description="Sign in to continue to your projects."
      footer={
        <>
          New to Weavo?{" "}
          <Link
            className="text-muted-foreground no-underline hover:underline"
            href="/signup"
          >
            Create an account
          </Link>
        </>
      }
    />
  );
}

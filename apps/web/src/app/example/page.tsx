import Link from "next/link";
import { ProjectList } from "@/features/projects/components/ProjectList";

const styles = {
  page: "[max-width:var(--size-example-page-max-width)] my-example-xl mx-auto py-0 px-example-md",
};

export default function ExamplePage() {
  return (
    <main className={styles.page}>
      <Link href="/">← Home</Link>
      <h1>Project list example</h1>
      <p>This example uses sample projects to illustrate the file structure.</p>
      <ProjectList />
    </main>
  );
}

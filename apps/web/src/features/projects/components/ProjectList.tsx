"use client";

import { useExampleProjects } from "../model/useExampleProjects";
import { useProjectSearch } from "../model/useProjectSearch";

const styles = {
  search:
    "block [width:min(100%,_var(--size-example-search-max-width))] p-example-sm mt-example-xs [border:var(--border-width-ui)_solid_var(--color-example-border)] [border-radius:var(--radius)] [font-family:inherit] [font-size:inherit] [font-weight:inherit] [line-height:inherit]",
  list: "grid gap-example-sm p-0 [list-style:none]",
  card: "p-example-md [border:var(--border-width-ui)_solid_var(--color-example-border)] [border-radius:var(--radius)] [&_h3]:m-0 [&_p]:m-0 [&_p]:mt-example-xs [&_p]:[color:var(--color-example-muted)]",
};

export function ProjectList() {
  const { data: projects = [], isPending, isError } = useExampleProjects();
  const { search, setSearch, matchingProjects } = useProjectSearch(projects);

  if (isPending) return <p role="status">Loading projects…</p>;
  if (isError) return <p role="alert">Could not load projects.</p>;

  return (
    <section aria-labelledby="projects-heading">
      <h2 id="projects-heading">Projects</h2>
      <label htmlFor="project-search">Search by project name</label>
      <input
        className={styles.search}
        id="project-search"
        type="search"
        value={search}
        onChange={(event) => setSearch(event.target.value)}
      />
      {matchingProjects.length === 0 ? (
        <p role="status">No projects match your search.</p>
      ) : (
        <ul className={styles.list}>
          {matchingProjects.map((project) => (
            <li className={styles.card} key={project.id}>
              <h3>{project.name}</h3>
              <p>Connected sources: {project.sourceCount}</p>
            </li>
          ))}
        </ul>
      )}
    </section>
  );
}

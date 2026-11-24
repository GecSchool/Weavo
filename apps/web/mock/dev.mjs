import { spawn } from "node:child_process";
import { createMockApi } from "./server.mjs";

const api = await createMockApi();
const port = Number(process.env.WEAVO_MOCK_PORT ?? 18081);
await new Promise((resolve, reject) =>
  api.listen(port, "127.0.0.1", resolve).once("error", reject),
);
console.log(`Weavo mock API listening on http://127.0.0.1:${port}`);
const next = spawn(
  process.execPath,
  ["node_modules/next/dist/bin/next", "dev", ...process.argv.slice(2)],
  {
    stdio: "inherit",
    env: {
      ...process.env,
      NEXT_PUBLIC_API_BASE_URL: "",
      WEAVO_MOCK_API_ORIGIN: `http://127.0.0.1:${port}`,
    },
  },
);
for (const signal of ["SIGINT", "SIGTERM"])
  process.once(signal, () => next.kill(signal));
next.once("error", () => {
  api.closeAllConnections();
  api.close();
  process.exitCode = 1;
});
next.once("exit", (code) => {
  api.closeAllConnections();
  api.close();
  process.exitCode = code ?? 0;
});

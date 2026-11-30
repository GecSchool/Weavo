import { describe, expect, it } from "vitest";
import { completeHttpUrl } from "./completeHttpUrl";

describe("completeHttpUrl", () => {
  it.each([
    ["example.com", "https://example.com"],
    [
      " example.com:8443/path?q=1&a=2#top ",
      "https://example.com:8443/path?q=1&a=2#top",
    ],
    [
      "example.com/notices?page={value}",
      "https://example.com/notices?page={value}",
    ],
    ["예시.한국/공고", "https://예시.한국/공고"],
    ["http://example.com/", "http://example.com/"],
    ["https://example.com/", "https://example.com/"],
    ["ftp://example.com", "ftp://example.com"],
    ["javascript:alert(1)", "javascript:alert(1)"],
    ["example.com:99999", "example.com:99999"],
    ["user@example.com", "user@example.com"],
    ["not-a-url", "not-a-url"],
    ["/notices", "/notices"],
    ["   ", ""],
  ])("completes %s without rewriting the address", (input, expected) => {
    expect(completeHttpUrl(input)).toBe(expected);
  });
});

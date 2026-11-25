import { extendTailwindMerge } from "tailwind-merge";

const mergeClasses = extendTailwindMerge({
  extend: {
    classGroups: {
      "font-size": [
        {
          text: [
            "auth-heading",
            "body-xs",
            "body-sm",
            "body-xs-relaxed",
            "body-sm-relaxed",
            "label-xs",
            "label-sm",
            "title-base",
            "title-lg",
            "title-workspace",
            "display-workspace",
            "rule-title",
            "rule-label",
            "rule-caption",
            "rule-column",
            "code-sm",
            "stat-value",
          ],
        },
      ],
    },
  },
});

export function classes(...values: (string | undefined | false)[]) {
  return mergeClasses(values.filter(Boolean).join(" "));
}

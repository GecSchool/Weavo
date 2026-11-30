import { StatusDot } from "@/shared/components/ui/StatusDot";

const tones = {
  complete: "font-medium text-status-ready",
  issue: "text-destructive",
  neutral: "text-muted-foreground",
};

export function AnalysisSourceStatus({
  label,
  tone,
}: {
  label: string;
  tone: keyof typeof tones;
}) {
  return <StatusDot className={tones[tone]}>{label}</StatusDot>;
}

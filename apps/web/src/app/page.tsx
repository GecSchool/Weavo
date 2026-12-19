import type { Metadata } from "next";
import { LandingDataAndApi } from "@/features/landing/components/LandingDataAndApi";
import { LandingFinalCall } from "@/features/landing/components/LandingFinalCall";
import { LandingFooter } from "@/features/landing/components/LandingFooter";
import { LandingHeader } from "@/features/landing/components/LandingHeader";
import { LandingHero } from "@/features/landing/components/LandingHero";
import { LandingReveal } from "@/features/landing/components/LandingReveal";
import { LandingUseCases } from "@/features/landing/components/LandingUseCases";
import { LandingWorkflow } from "@/features/landing/components/LandingWorkflow";
import { LandingWorkflowScrollGate } from "@/features/landing/components/LandingWorkflowScrollGate";
import styles from "@/features/landing/components/landing.module.css";

export const metadata: Metadata = {
  title: "Weavo — Turn public web pages into structured datasets",
};

export default function Home() {
  return (
    <div className={styles.page}>
      <div className={styles.container}>
        <LandingHeader />
      </div>
      <main>
        <div className={styles.container}>
          <LandingHero />
          <LandingWorkflowScrollGate>
            <LandingWorkflow />
          </LandingWorkflowScrollGate>
          <LandingUseCases />
          <LandingDataAndApi />
        </div>
        <div className={styles.closingViewport}>
          <LandingReveal variant="surface" className={styles.closingDark}>
            <div className={styles.container}>
              <LandingFinalCall />
              <LandingFooter />
            </div>
          </LandingReveal>
        </div>
      </main>
    </div>
  );
}

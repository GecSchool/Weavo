"use client";

import { useState } from "react";
import { twMerge } from "tailwind-merge";
import { ProjectCard } from "@/features/projects/components/ProjectCard";
import {
  Alert,
  AlertDescription,
  AlertDialog,
  AlertTitle,
  Badge,
  Button,
  Checkbox,
  Dialog,
  FormField,
  Input,
  IconButton,
  Label,
  Logo,
  RadioGroup,
  Spinner,
  Switch,
  Select,
  Separator,
  Skeleton,
  Table,
  TableBody,
  TableCell,
  TableHead,
  TableHeader,
  TableRow,
  Textarea,
  Tooltip,
} from "@/shared/components/ui";

const styles = {
  page: "[min-height:100vh] bg-showcase-page text-secondary-foreground font-showcase",
  header:
    "[height:var(--size-showcase-header-height)] flex items-center justify-between py-0 px-showcase-header-x bg-background [border-bottom:var(--border-width-ui)_solid_var(--color-showcase-header-border)] max-showcase:py-0 max-showcase:px-showcase-20",
  brand:
    "flex items-center gap-3 text-[length:var(--text-body-xs)] font-bold [letter-spacing:var(--tracking-showcase-label)]",
  divider: "text-showcase-divider my-0 mx-showcase-3",
  headerNote:
    "text-showcase-label text-[length:var(--text-showcase-xs)] [letter-spacing:var(--tracking-showcase-note)] font-bold [&_span]:text-showcase-strong [&_span]:ml-3 max-showcase:hidden",
  content:
    "[max-width:var(--size-showcase-content-width)] py-0 px-6 my-0 mx-auto",
  intro:
    "flex [align-items:flex-end] justify-between gap-showcase-20 pt-showcase-72 px-0 pb-showcase-54 [border-bottom:var(--border-width-ui)_solid_var(--color-showcase-intro-border)] [&_h1]:mt-showcase-17 [&_h1]:mx-0 [&_h1]:mb-showcase-10 [&_h1]:text-[length:var(--text-showcase-display)] [&_h1]:[letter-spacing:var(--tracking-showcase-title)] [&_h1]:[line-height:var(--leading-showcase-heading)] [&_p]:m-0 [&_p]:text-showcase-description [&_p]:text-[length:var(--text-body-sm)] [&_p]:[line-height:var(--leading-showcase-body)] max-showcase:pt-showcase-45 max-showcase:px-0 max-showcase:pb-showcase-35 max-showcase:[align-items:start] max-showcase:flex-col max-showcase:[&_h1]:text-[length:var(--text-showcase-display-sm)]",
  eyebrow:
    "text-[length:var(--text-showcase-xs)] font-bold [letter-spacing:var(--tracking-showcase-eyebrow)] text-showcase-eyebrow flex items-center gap-2 [&_span]:[width:var(--size-showcase-dot)] [&_span]:[height:var(--size-showcase-dot)] [&_span]:[border-radius:50%] [&_span]:bg-showcase-status",
  sectionHead:
    "[&_span]:text-[length:var(--text-showcase-xs)] [&_span]:font-bold [&_span]:[letter-spacing:var(--tracking-showcase-eyebrow)] [&_span]:text-showcase-label [&_p]:m-0 [&_p]:text-showcase-description [&_p]:text-[length:var(--text-body-sm)] [&_p]:[line-height:var(--leading-showcase-body)] flex justify-between [align-items:end] mb-showcase-20 [&_h2]:text-[length:var(--text-showcase-heading)] [&_h2]:[letter-spacing:var(--tracking-showcase-section)] [&_h2]:mt-2 [&_h2]:mx-0 [&_h2]:mb-showcase-5 [&_code]:text-showcase-meta [&_code]:text-[length:var(--text-showcase-code)] [&_code]:font-mono max-showcase:[&_code]:hidden",
  rowLabel:
    "text-[length:var(--text-showcase-xs)] font-bold [letter-spacing:var(--tracking-showcase-eyebrow)] text-showcase-label mb-showcase-14",
  versionDot:
    "[width:var(--size-showcase-dot)] [height:var(--size-showcase-dot)] [border-radius:50%] bg-showcase-status",
  version:
    "[border:var(--border-width-ui)_solid_var(--color-showcase-version-border)] rounded-md bg-background py-showcase-11 px-showcase-13 text-showcase-description text-[length:var(--text-showcase-xs)] [letter-spacing:var(--tracking-showcase-version)] font-bold flex items-center gap-2 whitespace-nowrap [&_strong]:text-showcase-version-text [&_strong]:ml-showcase-6",
  section: "pt-showcase-48 px-0 pb-0",
  panel:
    "bg-background [border:var(--border-width-ui)_solid_var(--color-showcase-panel-border)] [border-radius:var(--radius-showcase-panel)] p-showcase-28 [box-shadow:var(--shadow-showcase-panel)] max-showcase:p-showcase-20",
  tablePanel:
    "bg-background [border:var(--border-width-ui)_solid_var(--color-showcase-panel-border)] [border-radius:var(--radius-showcase-panel)] p-6 [box-shadow:var(--shadow-showcase-panel)] max-showcase:[overflow:auto]",
  buttonRow: "flex items-center flex-wrap gap-3 [&_+_div]:my-6 [&_+_div]:mx-0",
  formGrid:
    "grid [grid-template-columns:repeat(2,_minmax(0,_1fr))] gap-y-showcase-25 gap-x-showcase-28 max-showcase:[grid-template-columns:1fr]",
  wide: "[grid-column:1/-1] max-showcase:[grid-column:auto]",
  checks:
    "[grid-column:1/-1] flex flex-wrap gap-showcase-30 [border-top:var(--border-width-ui)_solid_var(--color-showcase-check-border)] pt-showcase-20 [&_label]:flex [&_label]:items-center [&_label]:gap-2 [&_label]:font-normal max-showcase:[grid-column:auto] max-showcase:flex-col max-showcase:gap-showcase-14",
  feedbackGrid:
    "grid [grid-template-columns:1fr_1fr] gap-showcase-48 max-showcase:[grid-template-columns:1fr]",
  badges: "flex gap-2 flex-wrap mb-showcase-30",
  skeletons:
    "grid gap-showcase-9 [max-width:var(--size-showcase-skeleton-width)] [&_div:nth-child(2)]:[width:80%] [&_div:nth-child(3)]:[width:55%]",
  alerts: "grid gap-3",
  dataGrid:
    "grid [grid-template-columns:0.85fr_1.6fr] gap-showcase-20 max-showcase:[grid-template-columns:1fr]",
  tableTitle:
    "flex justify-between items-center mb-showcase-20 [&_h3]:mt-0 [&_h3]:mx-0 [&_h3]:mb-showcase-5 [&_h3]:text-[length:var(--text-showcase-md)] [&_p]:m-0 [&_p]:text-showcase-meta [&_p]:text-[length:var(--text-body-xs)]",
  dialogGrid:
    "grid [grid-template-columns:1fr_1fr] gap-showcase-20 bg-showcase-dialog-background max-showcase:[grid-template-columns:1fr]",
  dialogPreview:
    "[min-height:var(--size-showcase-dialog-min-height)] p-6 [border:var(--border-width-ui)_solid_var(--color-border)] rounded-md bg-background flex flex-col [&_p]:text-muted-foreground [&_p]:text-[length:var(--text-showcase-sm)]",
  previewTitle:
    "flex justify-between text-[length:var(--text-title-base)] font-semibold [&_span]:text-showcase-dialog-icon [&_span]:font-normal",
  previewActions: "flex justify-end gap-2 mt-auto",
  footer:
    "flex justify-between pt-showcase-55 px-0 pb-showcase-36 text-showcase-footer text-[length:var(--text-showcase-xs)] font-bold [letter-spacing:var(--tracking-showcase-footer)] max-showcase:gap-showcase-20",
};

export default function ComponentsPage() {
  const [dialogOpen, setDialogOpen] = useState(false);
  const [confirmOpen, setConfirmOpen] = useState(false);
  return (
    <main className={styles.page}>
      <header className={styles.header}>
        <div className={styles.brand}>
          <Logo /> <span className={styles.divider}>/</span> DESIGN SYSTEM
        </div>
        <span className={styles.headerNote}>
          COMPONENT LIBRARY <span>01</span>
        </span>
      </header>
      <div className={styles.content}>
        <div className={styles.intro}>
          <div>
            <div className={styles.eyebrow}>
              <span /> WEAVO UI FOUNDATIONS
            </div>
            <h1>UI components</h1>
            <p>Shared Weavo components and their states.</p>
          </div>
          <div className={styles.version}>
            <span className={styles.versionDot} /> COMPONENT PREVIEW{" "}
            <strong>v 1.0</strong>
          </div>
        </div>
        <section className={styles.section}>
          <div className={styles.sectionHead}>
            <div>
              <span>01 / ACTIONS</span>
              <h2>Buttons</h2>
              <p>
                Button variants for primary, secondary, and destructive actions.
              </p>
            </div>
            <code>Button</code>
          </div>
          <div className={styles.panel}>
            <div className={styles.rowLabel}>VARIANTS</div>
            <div className={styles.buttonRow}>
              <Button>Primary button</Button>
              <Button variant="destructive">Delete</Button>
              <Button variant="outline">Secondary button</Button>
              <Button variant="secondary">Secondary</Button>
              <Button variant="ghost">Ghost</Button>
              <Button variant="link">Learn more</Button>
            </div>
            <Separator />
            <div className={styles.rowLabel}>SIZES & STATES</div>
            <div className={styles.buttonRow}>
              <Button size="sm">Small</Button>
              <Button>Default</Button>
              <Button size="lg">Large</Button>
              <Tooltip content="Add a source">
                <IconButton icon="add" label="Add source" variant="default" />
              </Tooltip>
              <Tooltip content="Copy API URL">
                <IconButton
                  icon="copy"
                  label="Copy API URL"
                  variant="outline"
                />
              </Tooltip>
              <Tooltip content="More actions">
                <IconButton icon="more" label="More actions" />
              </Tooltip>
              <Button disabled>Disabled</Button>
              <Button variant="outline" disabled>
                Disabled
              </Button>
            </div>
          </div>
        </section>
        <section className={styles.section}>
          <div className={styles.sectionHead}>
            <div>
              <span>02 / FORM ELEMENTS</span>
              <h2>Form controls</h2>
              <p>Inputs with labels, hints, and error messages.</p>
            </div>
            <code>Input · Select · Checkbox</code>
          </div>
          <div className={`${styles.panel} ${styles.formGrid}`}>
            <FormField
              id="project-name"
              label="Project name"
              hint="Enter a name that identifies the project."
              required
            >
              {(props) => (
                <Input {...props} placeholder="Example: Public grants" />
              )}
            </FormField>
            <FormField
              id="source-url"
              label="Source URL"
              error="Enter a valid URL."
            >
              {(props) => <Input {...props} defaultValue="weavo.example" />}
            </FormField>
            <FormField id="field-type" label="Field type">
              {(props) => (
                <Select
                  {...props}
                  defaultValue="text"
                  options={[
                    { value: "text", label: "Text" },
                    { value: "number", label: "Number" },
                    { value: "date", label: "Date" },
                  ]}
                />
              )}
            </FormField>
            <FormField id="disabled-input" label="Disabled">
              {(props) => (
                <Input {...props} placeholder="Unavailable" disabled />
              )}
            </FormField>
            <div className={styles.wide}>
              <FormField
                id="description"
                label="Project description"
                hint="Describe the data this project should collect."
              >
                {(props) => (
                  <Textarea
                    {...props}
                    placeholder="What data would you like to collect?"
                    rows={3}
                  />
                )}
              </FormField>
            </div>
            <RadioGroup
              name="field-location"
              legend="Field location"
              defaultValue="list"
              options={[
                { value: "list", label: "List page" },
                { value: "detail", label: "Detail page" },
                { value: "unavailable", label: "Unavailable", disabled: true },
              ]}
            />
            <div className="grid content-start gap-2">
              <Label htmlFor="email-notifications">Email notifications</Label>
              <Switch id="email-notifications" defaultChecked />
              <Label htmlFor="disabled-notifications">
                Unavailable notifications
              </Label>
              <Switch id="disabled-notifications" disabled />
            </div>
            <div className={styles.checks}>
              <Label>
                <Checkbox defaultChecked /> Notify me about collection results
              </Label>
              <Label>
                <Checkbox /> Notify me about changes
              </Label>
              <Label>
                <Checkbox disabled /> Disabled
              </Label>
            </div>
          </div>
        </section>
        <section className={styles.section}>
          <div className={styles.sectionHead}>
            <div>
              <span>03 / FEEDBACK</span>
              <h2>Status and feedback</h2>
              <p>Badges and messages for common states.</p>
            </div>
            <code>Badge · Alert · Skeleton</code>
          </div>
          <div className={`${styles.panel} ${styles.feedbackGrid}`}>
            <div>
              <div className={styles.rowLabel}>BADGES</div>
              <div className={styles.badges}>
                <Badge>Default</Badge>
                <Badge variant="secondary">In review</Badge>
                <Badge variant="outline">Pending</Badge>
                <Badge variant="destructive">Error</Badge>
              </div>
              <div className={styles.rowLabel}>LOADING</div>
              <div className="mb-3 flex items-center gap-3">
                <Spinner size="sm" label="Loading data" />
                <Spinner label="Checking sources" />
                <Spinner size="lg" label="Analyzing" />
              </div>
              <div className={styles.skeletons}>
                <Skeleton />
                <Skeleton />
                <Skeleton />
              </div>
            </div>
            <div className={styles.alerts}>
              <Alert>
                <AlertTitle>Review the collection results</AlertTitle>
                <AlertDescription>
                  Review the extracted data to finish setup.
                </AlertDescription>
              </Alert>
              <Alert variant="destructive">
                <AlertTitle>Collection could not finish</AlertTitle>
                <AlertDescription>
                  Check the source URL and try again.
                </AlertDescription>
              </Alert>
            </div>
          </div>
        </section>
        <section className={styles.section}>
          <div className={styles.sectionHead}>
            <div>
              <span>04 / DATA DISPLAY</span>
              <h2>Data display</h2>
              <p>A table for reviewing recent records.</p>
            </div>
            <code>Card · Table · Separator</code>
          </div>
          <div className={styles.dataGrid}>
            <ProjectCard
              name="Public grants monitor"
              purpose="Collect public grant opportunities from multiple sources."
              status="ready"
              lastSuccessfulUpdate="Today"
              href="/example"
            />
            <div className={styles.tablePanel}>
              <div className={styles.tableTitle}>
                <div>
                  <h3>Recent records</h3>
                  <p>Latest results from connected sources.</p>
                </div>
                <Button size="sm" variant="outline">
                  View all
                </Button>
              </div>
              <Table>
                <TableHeader>
                  <TableRow>
                    <TableHead>Title</TableHead>
                    <TableHead>Source</TableHead>
                    <TableHead>Status</TableHead>
                  </TableRow>
                </TableHeader>
                <TableBody>
                  <TableRow>
                    <TableCell>Youth entrepreneurship grants</TableCell>
                    <TableCell>Seoul Metropolitan Government</TableCell>
                    <TableCell>
                      <Badge variant="secondary">Collected</Badge>
                    </TableCell>
                  </TableRow>
                  <TableRow data-state="selected">
                    <TableCell>2026 regional innovation call</TableCell>
                    <TableCell>Public data portal</TableCell>
                    <TableCell>
                      <Badge variant="outline">Review needed</Badge>
                    </TableCell>
                  </TableRow>
                  <TableRow>
                    <TableCell>Small business growth support</TableCell>
                    <TableCell>Ministry of SMEs and Startups</TableCell>
                    <TableCell>
                      <Badge variant="secondary">Collected</Badge>
                    </TableCell>
                  </TableRow>
                </TableBody>
              </Table>
            </div>
          </div>
        </section>
        <section className={styles.section}>
          <div className={styles.sectionHead}>
            <div>
              <span>05 / OVERLAYS</span>
              <h2>Dialogs</h2>
              <p>Dialogs for editing and confirming actions.</p>
            </div>
            <code>Dialog · AlertDialog</code>
          </div>
          <div className={twMerge(styles.panel, styles.dialogGrid)}>
            <div className={styles.dialogPreview}>
              <div className={styles.previewTitle}>
                Edit project <span>×</span>
              </div>
              <p>Update the project details.</p>
              <div className={styles.previewActions}>
                <Button size="sm" onClick={() => setDialogOpen(true)}>
                  Open dialog
                </Button>
              </div>
            </div>
            <div className={styles.dialogPreview}>
              <div className={styles.previewTitle}>Delete this project?</div>
              <p>This action is permanent.</p>
              <div className={styles.previewActions}>
                <Button size="sm" variant="outline">
                  Cancel
                </Button>
                <Button
                  size="sm"
                  variant="destructive"
                  onClick={() => setConfirmOpen(true)}
                >
                  Open confirmation
                </Button>
              </div>
            </div>
          </div>
        </section>
        <footer className={styles.footer}>
          <span>
            WEAVO <span className={styles.divider}>/</span> COMPONENT LIBRARY
          </span>
          <span>Built for clarity and consistency.</span>
        </footer>
      </div>
      <Dialog
        open={dialogOpen}
        onOpenChange={setDialogOpen}
        title="Edit project"
        description="Update the project details."
        actions={<Button onClick={() => setDialogOpen(false)}>Confirm</Button>}
      />
      <AlertDialog
        open={confirmOpen}
        onOpenChange={setConfirmOpen}
        title="Delete this project?"
        description="This action is permanent."
        actions={
          <>
            <Button variant="outline" onClick={() => setConfirmOpen(false)}>
              Cancel
            </Button>
            <Button variant="destructive" onClick={() => setConfirmOpen(false)}>
              Delete
            </Button>
          </>
        }
      />
    </main>
  );
}

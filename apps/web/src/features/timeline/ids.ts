/** Element ids of the gantt that other parts of it (or tests) refer to. Task ids are UUIDs, safe in ids and selectors. */

/** The element that describes a bar's schedule conflict (`aria-describedby`). */
export function warningElementId(taskId: string): string {
  return `gantt-warning-${taskId}`;
}

/** The "set dates" button of a task without dates, focused again when its dialog closes without dates. */
export function unscheduledButtonId(chartId: string, taskId: string): string {
  return `${chartId}-unscheduled-${taskId}`;
}

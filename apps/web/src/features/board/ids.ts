/** The board's columns area — the focus target after a control that removed itself (a filter reset). */
export const BOARD_COLUMNS_ID = 'board-columns';

/** A column's heading, focused when a moved card is no longer on the board (filtered out or cut at 2,000). */
export function columnHeadingId(statusId: string): string {
  return `board-column-${statusId}-heading`;
}

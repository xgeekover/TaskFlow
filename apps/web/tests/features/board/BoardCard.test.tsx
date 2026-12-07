import { screen, within } from '@testing-library/react';
import { afterEach, beforeEach, describe, expect, it } from 'vitest';

import type { components } from '@/api/generated/schema';
import { BoardCard } from '@/features/board/BoardCard';
import { changeLanguage } from '@/i18n/i18n';

import { installFakeApi } from '../../support/fake-api';
import { taskSummary } from '../../support/fixtures';
import { renderRoute, withRootRoute } from '../../test-utils';

type TaskSummary = components['schemas']['TaskSummary'];

const noop = () => undefined;

/** One card on its own (a read-only one — no menu moves, no drag), in a list like the board's column. */
async function renderCard(task: TaskSummary) {
  const card = (
    <ul aria-label="cards">
      <BoardCard
        task={task}
        columns={[]}
        allowed={null}
        canMove={false}
        pending={false}
        dragged={false}
        drag={undefined}
        onMove={noop}
        onMenuOpenChange={noop}
        focusRequest={null}
        onFocused={noop}
      />
    </ul>
  );
  renderRoute('/card', withRootRoute([{ path: '/card', element: card }]));
  return within(await screen.findByRole('listitem'));
}

describe('a board card in the WBS (D-132, WBS-12 — AC-390(d))', () => {
  beforeEach(async () => {
    installFakeApi();
    await changeLanguage('ko');
  });

  afterEach(async () => {
    await changeLanguage('ko');
  });

  it('shows the task\'s WBS code with a spoken name, before its title', async () => {
    const card = await renderCard(taskSummary({ title: '화면 설계', depth: 1, wbsCode: '1.2', parentTaskId: null }));

    const code = card.getByText('1.2', { exact: false });
    expect(code).toHaveTextContent('WBS 코드: 1.2');
    const link = card.getByRole('link', { name: '화면 설계' });
    // The code comes first in reading order.
    expect(code.compareDocumentPosition(link) & Node.DOCUMENT_POSITION_FOLLOWING).toBeTruthy();
  });

  it('marks a summary task with the "요약" badge and its progress in words', async () => {
    const card = await renderCard(
      taskSummary({ title: '출시 준비', wbsCode: '2', subtaskCount: 3, progress: { done: 1, total: 3 } }),
    );

    expect(card.getByText('요약')).toBeInTheDocument();
    expect(card.getByText('진척 1/3')).toBeInTheDocument();
    expect(card.getByText('2', { exact: false })).toHaveTextContent('WBS 코드: 2');
  });

  it('says "진척 —" for a summary with nothing to count (every leaf cancelled, or no progress) — never 0/0', async () => {
    const card = await renderCard(taskSummary({ subtaskCount: 2, progress: { done: 0, total: 0 } }));

    expect(card.getByText('요약')).toBeInTheDocument();
    expect(card.getByText('진척 —')).toBeInTheDocument();
    expect(card.queryByText(/0\/0/)).not.toBeInTheDocument();
  });

  it('has no badge or progress on a leaf, and no code where the server gives none', async () => {
    const leaf = await renderCard(taskSummary({ subtaskCount: 0, wbsCode: '1.1.1', progress: null }));

    expect(leaf.queryByText('요약')).not.toBeInTheDocument();
    expect(leaf.queryByText(/진척/)).not.toBeInTheDocument();
    expect(leaf.getByText('1.1.1', { exact: false })).toHaveTextContent('WBS 코드: 1.1.1');
  });

  it('shows no code line for a task without a code (archived or a dashboard projection — null)', async () => {
    const card = await renderCard(taskSummary({ title: '코드 없음', wbsCode: null, depth: null }));

    expect(card.queryByText(/WBS 코드/)).not.toBeInTheDocument();
    expect(card.getByRole('link', { name: '코드 없음' })).toBeInTheDocument();
  });

  it('speaks English in English', async () => {
    await changeLanguage('en');
    const card = await renderCard(taskSummary({ wbsCode: '3.1', subtaskCount: 1, progress: { done: 1, total: 1 } }));

    expect(card.getByText('Summary')).toBeInTheDocument();
    expect(card.getByText('Progress 1/1')).toBeInTheDocument();
    expect(card.getByText('3.1', { exact: false })).toHaveTextContent('WBS code: 3.1');
  });
});

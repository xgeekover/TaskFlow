import { QueryClient } from '@tanstack/react-query';
import { describe, expect, it } from 'vitest';

import { commentRepliesQuery, REPLIES_PAGE_SIZE } from '@/features/comments/api';
import { LIMITS } from '@/lib/limits';

import { type FakeApi, installFakeApi, json, problem } from '../../support/fake-api';
import { comment, installCollaboration } from '../../support/fake-collaboration';
import { TASK_ID } from '../../support/fixtures';

function queryClient(): QueryClient {
  return new QueryClient({ defaultOptions: { queries: { retry: false } } });
}

function replyCalls(api: FakeApi): string[] {
  return api
    .callsTo('GET', '/comments/:commentId/replies')
    .map((call) => `${call.path}?page=${call.query.get('page')}&size=${call.query.get('size')}`);
}

/** A thread of `count` replies a second apart, oldest first ("답글 1" …). */
function thread(count: number) {
  const parent = comment({ body: '부모 의견' });
  const replies = Array.from({ length: count }, (_, index) =>
    comment({
      body: `답글 ${index + 1}`,
      parentCommentId: parent.id,
      createdAt: new Date(Date.parse('2026-11-01T02:00:00Z') + index * 1000).toISOString().replace('.000Z', 'Z'),
    }),
  );
  return { parent, replies };
}

describe('every reply of a thread (listCommentReplies — D-080)', () => {
  it('reads pages of 100 in turn, oldest first, up to the last page the server names', async () => {
    const api = installFakeApi();
    const { parent, replies } = thread(230);
    // Stored in any order: the server answers oldest first (`createdAt` → `id`).
    installCollaboration(api, { comments: [...replies].reverse().concat(parent) });

    const all = await queryClient().fetchQuery(commentRepliesQuery(TASK_ID, parent.id));

    expect(all.map((reply) => reply.body)).toEqual(replies.map((reply) => reply.body));
    expect(replyCalls(api)).toEqual(
      [0, 1, 2].map((page) => `/comments/${parent.id}/replies?page=${page}&size=${REPLIES_PAGE_SIZE}`),
    );
  });

  it('asks once for a thread that fits one page — also for none, and for a reply\'s id (an empty page)', async () => {
    const api = installFakeApi();
    const { parent, replies } = thread(100);
    const lonely = comment({ body: '답글 없는 의견' });
    installCollaboration(api, { comments: [parent, ...replies, lonely] });
    const client = queryClient();

    expect(await client.fetchQuery(commentRepliesQuery(TASK_ID, parent.id))).toHaveLength(100);
    expect(await client.fetchQuery(commentRepliesQuery(TASK_ID, lonely.id))).toEqual([]);
    const reply = replies[0];
    if (!reply) throw new Error('no reply');
    expect(await client.fetchQuery(commentRepliesQuery(TASK_ID, reply.id))).toEqual([]);
    expect(replyCalls(api)).toEqual(
      [parent.id, lonely.id, reply.id].map((id) => `/comments/${id}/replies?page=0&size=100`),
    );
  });

  it('never asks for more than 5 pages — 500 replies at most (D-049) — whatever a response claims', async () => {
    const api = installFakeApi();
    api.on('GET', '/comments/:commentId/replies', (call) =>
      json({
        items: [comment({ body: `쪽 ${call.query.get('page')}` })],
        page: Number(call.query.get('page')),
        size: 100,
        totalElements: 100_000,
        totalPages: 1000,
      }),
    );

    const all = await queryClient().fetchQuery(commentRepliesQuery(TASK_ID, 'thread'));

    expect(Math.ceil(LIMITS.repliesPerCommentMax / REPLIES_PAGE_SIZE)).toBe(5);
    expect(replyCalls(api)).toHaveLength(5);
    expect(all.map((reply) => reply.body)).toEqual(['쪽 0', '쪽 1', '쪽 2', '쪽 3', '쪽 4']);
  });

  it('fails as a whole when a page fails — never half a thread in place of its first replies', async () => {
    const api = installFakeApi();
    api.on('GET', '/comments/:commentId/replies', (call) =>
      call.query.get('page') === '0'
        ? json({ items: [comment()], page: 0, size: 100, totalElements: 150, totalPages: 2 })
        : problem(500, 'INTERNAL_ERROR'),
    );

    await expect(queryClient().fetchQuery(commentRepliesQuery(TASK_ID, 'thread'))).rejects.toMatchObject({
      status: 500,
    });
    expect(replyCalls(api)).toHaveLength(2);
  });

  it('is an unknown or unreadable comment\'s 404 (the same answer for both)', async () => {
    const api = installFakeApi();
    installCollaboration(api, { comments: [] });

    await expect(
      queryClient().fetchQuery(commentRepliesQuery(TASK_ID, '0192f5d0-0000-7000-8000-00000000dead')),
    ).rejects.toMatchObject({ status: 404 });
  });
});

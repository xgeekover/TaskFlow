/**
 * E2E-10 댓글 및 파일 첨부 (testing-strategy §5.4) — AC-201, AC-202, AC-203, AC-205, AC-206, AC-221, AC-225, AC-226,
 * AC-228 (D-024, D-025, D-044, D-046, D-050, D-075, D-076, D-077). Korean and English (every flow runs in both since
 * P8-T13).
 *
 * Three people in three browsers on one task: A (manager — the project's owner), B (member), C (viewer). A comments, B
 * replies by keyboard (a reply offers no reply), A edits ("edited" with the time) and B sees no edit control on it.
 * A attaches a PNG to the task (preview through the same-origin proxy, with the server's headers) and a PDF with a
 * Korean name to the comment (no preview; the browser saves it under that name, byte for byte), then tries `.html` and
 * `.svg` (refused by the server — the screen has no `accept` filter, D-075 — with `FILE_TYPE_NOT_ALLOWED` in words).
 * C previews, has no task upload control (the server says 403 anyway) and attaches a file to C's own comment by
 * keyboard. A deletes the comment: a placeholder keeps its place and its reply, and its file leaves every list. A
 * comment of markup stays text and no dialog ever opens; the activity history names the files, never a comment's text.
 * Every screen state is checked with axe; every step is read back through the API.
 */
import { readFileSync } from 'node:fs';

import type { Locator, Page } from '@playwright/test';

import {
  addProjectMember,
  addWorkspaceMember,
  apiGetProblem,
  type Attachment,
  attachmentBytesPath,
  type Comment,
  createComment,
  createProject,
  createTask,
  createTeamWorkspace,
  newAccount,
  register,
  taskActivities,
  taskAttachments,
  taskComments,
  type TestAccount,
  uploadProblem,
} from './support/api';
import { htmlFile, pdfFile, pngFile, type SampleFile, svgFile, textFile } from './support/files';
import { checkScreen, expect, test, type Translate } from './support/fixtures';
import { apiResponsesTo, apiResponseTo, shownDateTime, shownFileSize } from './support/ui';

/** The task screen's two sections of this flow (named by their headings — src/components/Section.tsx). */
function commentsOf(page: Page, t: Translate): Locator {
  return page.getByRole('region', { name: t('comment:sectionTitle'), exact: true });
}

function attachmentsOf(page: Page, t: Translate): Locator {
  return page.getByRole('region', { name: t('attachment:title'), exact: true });
}

/** The attachment table's row of a file: the one whose name link is that file (the name is the download link). */
function rowOf(page: Page, t: Translate, fileName: string): Locator {
  return attachmentsOf(page, t)
    .getByRole('table', { name: t('attachment:table.caption'), exact: true })
    .getByRole('row')
    .filter({ has: page.getByRole('link', { name: fileName, exact: true }) });
}

/** Picks files the way a person does: the button opens the browser's file chooser (no `accept` filter — D-075). */
async function chooseFiles(page: Page, opener: () => Promise<void>, files: SampleFile[]): Promise<void> {
  const chooser = page.waitForEvent('filechooser');
  await opener();
  await (await chooser).setFiles(files);
}

test.describe('E2E-10 comments and attachments', () => {
  test(
    'E2E-10 three people comment, reply and edit; attach, preview and download files; refused types; a viewer\'s own comment file; a deleted comment keeps its reply',
    {
      tag: ['@E2E-10', '@AC-201', '@AC-202', '@AC-203', '@AC-205', '@AC-206', '@AC-221', '@AC-225', '@AC-226', '@AC-228'],
    },
    async ({ page, openPage, t, lang, watch }, testInfo) => {
      const timeZone = testInfo.project.use.timezoneId ?? 'Asia/Seoul';
      const options = { locale: lang, timeZone } as const;
      const managerA = newAccount('10', testInfo, '관리자');
      const memberB = newAccount('10', testInfo, '구성원');
      const viewerC = newAccount('10', testInfo, '열람자');
      // Each person signs in in a browser of their own (registering through it signs that browser in).
      const a = await register(page.request, managerA, options);
      const memberPage = await openPage();
      const b = await register(memberPage.request, memberB, options);
      const viewerPage = await openPage();
      const c = await register(viewerPage.request, viewerC, options);

      const workspace = await createTeamWorkspace(page.request, `E2E-10 ${managerA.suffix}`);
      await addWorkspaceMember(page.request, workspace.id, memberB.email);
      await addWorkspaceMember(page.request, workspace.id, viewerC.email);
      const project = await createProject(page.request, { workspaceId: workspace.id, name: `회의 준비 ${managerA.suffix}` });
      await addProjectMember(page.request, project.id, b.id, 'MEMBER');
      await addProjectMember(page.request, project.id, c.id, 'VIEWER');
      const task = await createTask(page.request, project.id, { title: `분기 회의 안건 정리 ${managerA.suffix}` });

      // AC-203: no dialog may open in any of the three browsers, whatever a comment contains.
      const dialogs: string[] = [];
      for (const browserPage of [page, memberPage, viewerPage]) {
        browserPage.on('dialog', (dialog) => {
          dialogs.push(`${dialog.type()}: ${dialog.message()}`);
          void dialog.dismiss();
        });
      }
      const commentsPath = `/api/v1/tasks/${task.id}/comments`;
      const taskUploadPath = `/api/v1/tasks/${task.id}/attachments`;
      const firstBody = `회의 안건 초안을 공유합니다 ${managerA.suffix}`;
      const editedBody = `회의 안건 초안을 공유합니다 — 시작은 오후 3시로 바꿨습니다 ${managerA.suffix}`;
      const replyBody = `확인했습니다. 발표 자료는 제가 맡겠습니다 ${managerA.suffix}`;
      const markupBody = '<script>alert(1)</script><img src=x onerror=alert(2)>';
      const viewerBody = `참고할 지난 회의 메모를 붙입니다 ${managerA.suffix}`;
      const png = pngFile('설계도.png');
      const pdf = pdfFile('회의록 최종.pdf');
      const note = textFile('참고 메모.txt', `지난 분기 회의 메모\n${managerA.suffix}\n`);

      /** A comment's article on a screen: named by its author and its time in the account's zone (FR-207). */
      const articleOf = async (on: Page, comment: Comment, author: TestAccount): Promise<Locator> => {
        const time = await shownDateTime(on, comment.createdAt, timeZone, lang);
        const key = comment.parentCommentId === null ? 'comment:item.label' : 'comment:item.replyLabel';
        return commentsOf(on, t).getByRole('article', { name: t(key, { author: author.displayName, time }), exact: true });
      };
      const newCommentBox = (on: Page) =>
        commentsOf(on, t).getByRole('textbox', { name: t('comment:form.newLabel'), exact: true });
      const postButton = (on: Page) =>
        commentsOf(on, t).getByRole('button', { name: t('comment:form.submit'), exact: true });

      let commentA: Comment | undefined;
      let replyB: Comment | undefined;

      await test.step('A writes the first comment: shown with A\'s name and the time in A\'s zone, focused', async () => {
        await page.goto(`/tasks/${task.id}`);
        await expect(page.getByRole('heading', { level: 1, name: task.title })).toBeVisible();
        await expect(commentsOf(page, t).getByText(t('comment:list.empty'), { exact: true })).toBeVisible();
        await newCommentBox(page).fill(firstBody);
        const created = await apiResponseTo(page, 'POST', commentsPath, () => postButton(page).click());
        expect(created.status()).toBe(201);
        commentA = (await created.json()) as Comment;
        // AC-201: the server makes the session's user the author.
        expect(commentA).toMatchObject({ author: { id: a.id }, parentCommentId: null, editedAt: null, body: firstBody });
        await expect(page.getByRole('alert').filter({ hasText: t('comment:created') })).toBeVisible();
        const article = await articleOf(page, commentA, managerA);
        await expect(article).toBeFocused();
        await expect(article).toContainText(managerA.displayName);
        await expect(article).toContainText(firstBody);
        await expect(commentsOf(page, t).getByText(t('comment:list.total', { count: 1 }), { exact: true })).toBeVisible();
        await expect(newCommentBox(page)).toHaveValue('');

        const [thread] = (await taskComments(page.request, task.id)).items;
        expect(thread).toMatchObject({
          id: commentA.id,
          author: { id: a.id, displayName: managerA.displayName },
          body: firstBody,
          replies: [],
        });
      });

      await test.step('B replies by keyboard; a reply has no reply control; B may not edit or delete A\'s comment', async () => {
        if (!commentA) throw new Error('no comment of A');
        await memberPage.goto(`/tasks/${task.id}`);
        const aOnB = await articleOf(memberPage, commentA, managerA);
        await expect(aOnB).toContainText(firstBody);
        await expect(aOnB.getByRole('button', { name: t('comment:item.edit'), exact: true })).toHaveCount(0);
        await expect(aOnB.getByRole('button', { name: t('comment:item.delete'), exact: true })).toHaveCount(0);
        await expect(aOnB.getByRole('button', { name: t('attachment:upload.commentButton'), exact: true })).toHaveCount(0);

        // K-5: reply, type and send with the keyboard only.
        await aOnB.getByRole('button', { name: t('comment:item.reply'), exact: true }).focus();
        await memberPage.keyboard.press('Enter');
        const replyBox = commentsOf(memberPage, t).getByRole('textbox', { name: t('comment:form.replyLabel'), exact: true });
        await expect(replyBox).toBeFocused();
        await memberPage.keyboard.type(replyBody);
        await memberPage.keyboard.press('Tab');
        await expect(
          commentsOf(memberPage, t).getByRole('button', { name: t('comment:form.replySubmit'), exact: true }),
        ).toBeFocused();
        const replied = await apiResponseTo(memberPage, 'POST', commentsPath, () => memberPage.keyboard.press('Enter'));
        expect(replied.status()).toBe(201);
        replyB = (await replied.json()) as Comment;
        // AC-202: the reply belongs to A's comment and its author is B (not the parent's author).
        expect(replyB).toMatchObject({ parentCommentId: commentA.id, author: { id: b.id }, body: replyBody });
        await expect(memberPage.getByRole('alert').filter({ hasText: t('comment:replied') })).toBeVisible();

        const replies = commentsOf(memberPage, t).getByRole('list', {
          name: t('comment:list.repliesLabel', { author: managerA.displayName }),
          exact: true,
        });
        const reply = replies.getByRole('article', {
          name: t('comment:item.replyLabel', {
            author: memberB.displayName,
            time: await shownDateTime(memberPage, replyB.createdAt, timeZone, lang),
          }),
          exact: true,
        });
        await expect(reply).toBeFocused();
        await expect(reply).toContainText(replyBody);
        // One level only (D-024): a reply offers no "Reply"; its author edits and deletes it.
        await expect(reply.getByRole('button', { name: t('comment:item.reply'), exact: true })).toHaveCount(0);
        await expect(reply.getByRole('button', { name: t('comment:item.edit'), exact: true })).toBeVisible();
        await expect(reply.getByRole('button', { name: t('comment:item.delete'), exact: true })).toBeVisible();
        await expect(aOnB.getByRole('button', { name: t('comment:item.reply'), exact: true })).toBeVisible();

        const [thread] = (await taskComments(memberPage.request, task.id)).items;
        expect(thread?.replies.map((r) => ({ id: r.id, author: r.author.id, parent: r.parentCommentId }))).toEqual([
          { id: replyB.id, author: b.id, parent: commentA.id },
        ]);
      });

      await test.step('B posts markup as a comment: it is text, no element is made and no dialog opens', async () => {
        await newCommentBox(memberPage).fill(markupBody);
        const created = await apiResponseTo(memberPage, 'POST', commentsPath, () => postButton(memberPage).click());
        expect(created.status()).toBe(201);
        const markup = (await created.json()) as Comment;
        // AC-203: stored as written.
        expect(markup.body).toBe(markupBody);
        const article = await articleOf(memberPage, markup, memberB);
        await expect(article).toContainText(markupBody);
        // The point is that no such element exists in the article (no role to look for a script by).
        await expect(article.locator('script, img')).toHaveCount(0);
        await checkScreen(memberPage, 'task comments with a reply (member)');
      });

      await test.step('A edits the comment: "edited" with the time; B sees the new text and still no edit control', async () => {
        if (!commentA) throw new Error('no comment of A');
        // A comes back to the task: B's reply is there, and it told A (COMMENT_REPLIED — the header counts it).
        await page.reload();
        await expect(
          page.getByRole('banner').getByRole('link', {
            name: t('common:header.notificationsUnread', { unread: 1 }),
            exact: true,
          }),
        ).toBeVisible();
        await expect(commentsOf(page, t).getByRole('article')).toHaveCount(3);
        const article = await articleOf(page, commentA, managerA);
        await article.getByRole('button', { name: t('comment:item.edit'), exact: true }).click();
        const editBox = article.getByRole('textbox', { name: t('comment:form.editLabel'), exact: true });
        await expect(editBox).toBeFocused();
        await expect(editBox).toHaveValue(firstBody);
        await editBox.fill(editedBody);
        const saved = await apiResponseTo(page, 'PATCH', `/api/v1/comments/${commentA.id}`, () =>
          article.getByRole('button', { name: t('comment:form.save'), exact: true }).click(),
        );
        expect(saved.status()).toBe(200);
        const edited = (await saved.json()) as Comment;
        expect(edited).toMatchObject({ body: editedBody, version: commentA.version + 1 });
        expect(edited.editedAt).not.toBeNull();
        commentA = edited;
        await expect(page.getByRole('alert').filter({ hasText: t('comment:updated') })).toBeVisible();
        const editedText = t('comment:item.editedAt', {
          time: await shownDateTime(page, edited.editedAt ?? '', timeZone, lang),
        });
        await expect(article).toContainText(editedBody);
        await expect(article).toContainText(editedText);
        await expect(article.getByRole('button', { name: t('comment:item.edit'), exact: true })).toBeFocused();

        await memberPage.reload();
        const aOnB = await articleOf(memberPage, edited, managerA);
        await expect(aOnB).toContainText(editedBody);
        await expect(aOnB).toContainText(editedText);
        await expect(aOnB.getByRole('button', { name: t('comment:item.edit'), exact: true })).toHaveCount(0);
        await expect(aOnB.getByRole('button', { name: t('comment:item.delete'), exact: true })).toHaveCount(0);

        const [thread] = (await taskComments(page.request, task.id)).items;
        expect(thread).toMatchObject({ id: edited.id, body: editedBody, editedAt: edited.editedAt, version: edited.version });
      });

      let pngAttachment: Attachment | undefined;
      let pdfAttachment: Attachment | undefined;

      await test.step('A attaches a PNG to the task: listed with size, type, uploader and time; previewed in a dialog', async () => {
        const section = attachmentsOf(page, t);
        await expect(section.getByText(t('attachment:empty'), { exact: true })).toBeVisible();
        const uploadButton = section.getByRole('button', { name: t('attachment:upload.button'), exact: true });
        const uploaded = await apiResponseTo(page, 'POST', taskUploadPath, () =>
          chooseFiles(page, () => uploadButton.click(), [png]),
        );
        expect(uploaded.status()).toBe(201);
        pngAttachment = (await uploaded.json()) as Attachment;
        // AC-221: the stored metadata is what was sent, typed by its bytes.
        expect(pngAttachment).toMatchObject({
          taskId: task.id,
          commentId: null,
          fileName: png.name,
          contentType: 'image/png',
          sizeBytes: png.buffer.length,
          previewable: true,
          uploadedBy: { id: a.id },
        });
        await expect(page.getByRole('alert').filter({ hasText: t('attachment:upload.done', { name: png.name }) })).toBeVisible();
        const row = rowOf(page, t, png.name);
        // Columns after the name (a row header): size, type, uploader, time, then the actions (FR-224).
        const cells = row.getByRole('cell');
        await expect(cells.nth(0)).toHaveText(await shownFileSize(page, png.buffer.length, lang));
        await expect(cells.nth(1)).toHaveText(t('attachment:type.png'));
        await expect(cells.nth(2)).toHaveText(managerA.displayName);
        await expect(cells.nth(3)).toHaveText(await shownDateTime(page, pngAttachment.createdAt, timeZone, lang));
        await expect(row.getByRole('button', { name: t('attachment:deleteFor', { name: png.name }), exact: true })).toBeVisible();
        await expect(section.getByText(t('attachment:count', { count: 1 }), { exact: true })).toBeVisible();

        const previewButton = row.getByRole('button', { name: t('attachment:previewFor', { name: png.name }), exact: true });
        await previewButton.click();
        const preview = page.getByRole('dialog', { name: png.name });
        // The image came through the same-origin proxy with the session cookie and decoded (48 × 48).
        await expect(preview.getByRole('img', { name: png.name, exact: true })).toHaveJSProperty('naturalWidth', 48);
        await checkScreen(page, 'attachment preview dialog');
        await preview.getByRole('button', { name: t('common:actions.close'), exact: true }).click();
        await expect(preview).toBeHidden();
        await expect(previewButton).toBeFocused();

        // AC-225: what the browser got for the preview — the bytes, as an inline image the page cannot run.
        const bytes = await page.request.get(attachmentBytesPath(pngAttachment.id, 'preview'));
        expect(bytes.status()).toBe(200);
        expect(bytes.headers()).toMatchObject({
          'content-type': 'image/png',
          'x-content-type-options': 'nosniff',
          'content-security-policy': "sandbox; default-src 'none'",
        });
        expect(bytes.headers()['content-disposition']).toMatch(/^inline;/);
        expect(bytes.headers()['cache-control']).toContain('no-store');
        expect((await bytes.body()).equals(png.buffer)).toBe(true);
      });

      await test.step('A attaches a PDF with a Korean name to the comment: no preview, downloaded under its name byte for byte', async () => {
        if (!commentA) throw new Error('no comment of A');
        const article = await articleOf(page, commentA, managerA);
        const commentUpload = article.getByRole('button', { name: t('attachment:upload.commentButton'), exact: true });
        const uploaded = await apiResponseTo(page, 'POST', `/api/v1/comments/${commentA.id}/attachments`, () =>
          chooseFiles(page, () => commentUpload.click(), [pdf]),
        );
        expect(uploaded.status()).toBe(201);
        pdfAttachment = (await uploaded.json()) as Attachment;
        expect(pdfAttachment).toMatchObject({
          taskId: task.id,
          commentId: commentA.id,
          fileName: pdf.name,
          contentType: 'application/pdf',
          sizeBytes: pdf.buffer.length,
          previewable: false,
          uploadedBy: { id: a.id },
        });
        const commentFiles = article.getByRole('list', { name: t('comment:item.attachmentsLabel'), exact: true });
        await expect(commentFiles.getByRole('link', { name: pdf.name, exact: true })).toBeVisible();
        const row = rowOf(page, t, pdf.name);
        await expect(row.getByRole('rowheader')).toContainText(t('attachment:fromComment'));
        await expect(row.getByRole('cell').nth(1)).toHaveText(t('attachment:type.pdf'));
        // AC-225: a PDF offers no preview anywhere, only the download.
        await expect(page.getByRole('button', { name: t('attachment:previewFor', { name: pdf.name }) })).toHaveCount(0);
        await expect(attachmentsOf(page, t).getByText(t('attachment:count', { count: 2 }), { exact: true })).toBeVisible();
        await checkScreen(page, 'task attachments and a comment file (manager)');

        // AC-226: the browser saves it under the Korean name, and the bytes are the uploaded ones.
        const downloading = page.waitForEvent('download');
        await row.getByRole('link', { name: pdf.name, exact: true }).click();
        const download = await downloading;
        expect(download.suggestedFilename()).toBe(pdf.name);
        const saved = readFileSync(await download.path());
        expect(saved.length).toBe(pdf.buffer.length);
        expect(saved.equals(pdf.buffer)).toBe(true);

        const answer = await page.request.get(attachmentBytesPath(pdfAttachment.id, 'download'));
        expect(answer.status()).toBe(200);
        const disposition = answer.headers()['content-disposition'] ?? '';
        expect(disposition).toMatch(/^attachment;/);
        expect(disposition.toLowerCase()).toContain(`filename*=utf-8''${encodeURIComponent(pdf.name).toLowerCase()}`);
        expect(answer.headers()['x-content-type-options']).toBe('nosniff');
        const refused = await apiGetProblem(page.request, `/attachments/${pdfAttachment.id}/preview`, 422);
        expect(refused.code).toBe('PREVIEW_NOT_SUPPORTED');
      });

      await test.step('A tries an .html and an .svg file at once: both refused with FILE_TYPE_NOT_ALLOWED in words', async () => {
        const section = attachmentsOf(page, t);
        const refusedFiles = [htmlFile('안내문.html'), svgFile('로고.svg')];
        watch.allowApiError('POST', new RegExp(`^${taskUploadPath}$`), 415);
        const answers = await apiResponsesTo(page, 'POST', taskUploadPath, refusedFiles.length, () =>
          chooseFiles(page, () => section.getByRole('button', { name: t('attachment:upload.button'), exact: true }).click(), refusedFiles),
        );
        for (const answer of answers) {
          expect(answer.status()).toBe(415);
          expect(((await answer.json()) as { code?: string }).code).toBe('FILE_TYPE_NOT_ALLOWED');
        }
        for (const file of refusedFiles) {
          await expect(
            section.getByRole('alert').filter({
              hasText: t('attachment:upload.failed', {
                name: file.name,
                reason: t('attachment:upload.errors.typeNotAllowed'),
              }),
            }),
          ).toBeVisible();
        }
        await checkScreen(page, 'refused uploads');
        expect((await taskAttachments(page.request, task.id)).map((attachment) => attachment.fileName)).toEqual([
          pdf.name,
          png.name,
        ]);
        for (const file of refusedFiles) {
          await section.getByRole('button', { name: t('attachment:upload.dismissFor', { name: file.name }), exact: true }).click();
        }
        await expect(section.getByRole('alert')).toHaveCount(0);
        await expect(section.getByRole('button', { name: t('attachment:upload.button'), exact: true })).toBeFocused();
      });

      await test.step('C (viewer) previews, has no task upload, and attaches a file to C\'s own comment by keyboard', async () => {
        if (!pngAttachment) throw new Error('no PNG');
        await viewerPage.goto(`/tasks/${task.id}`);
        await expect(viewerPage.getByRole('heading', { level: 1, name: task.title })).toBeVisible();
        const section = attachmentsOf(viewerPage, t);
        await expect(section.getByText(t('attachment:upload.viewerHint'), { exact: true })).toBeVisible();
        await expect(section.getByRole('button', { name: t('attachment:upload.button'), exact: true })).toHaveCount(0);
        // Nobody else's file can be deleted by a viewer.
        await expect(section.getByRole('button', { name: t('attachment:deleteFor', { name: png.name }) })).toHaveCount(0);

        await rowOf(viewerPage, t, png.name)
          .getByRole('button', { name: t('attachment:previewFor', { name: png.name }), exact: true })
          .click();
        const preview = viewerPage.getByRole('dialog', { name: png.name });
        await expect(preview.getByRole('img', { name: png.name, exact: true })).toHaveJSProperty('naturalWidth', 48);
        await viewerPage.keyboard.press('Escape');
        await expect(preview).toBeHidden();

        // Viewers write comments (FR-202) and attach files to their own (D-044).
        await newCommentBox(viewerPage).fill(viewerBody);
        const created = await apiResponseTo(viewerPage, 'POST', commentsPath, () => postButton(viewerPage).click());
        expect(created.status()).toBe(201);
        const commentC = (await created.json()) as Comment;
        const article = await articleOf(viewerPage, commentC, viewerC);
        const attach = article.getByRole('button', { name: t('attachment:upload.commentButton'), exact: true });
        await attach.focus();
        const uploaded = await apiResponseTo(viewerPage, 'POST', `/api/v1/comments/${commentC.id}/attachments`, () =>
          chooseFiles(viewerPage, () => viewerPage.keyboard.press('Enter'), [note]),
        );
        expect(uploaded.status()).toBe(201);
        // AC-228: 201 for a viewer's own comment.
        expect((await uploaded.json()) as Attachment).toMatchObject({
          commentId: commentC.id,
          fileName: note.name,
          contentType: 'text/plain',
          uploadedBy: { id: c.id },
        });
        await expect(
          article
            .getByRole('list', { name: t('comment:item.attachmentsLabel'), exact: true })
            .getByRole('link', { name: note.name, exact: true }),
        ).toBeVisible();
        await expect(rowOf(viewerPage, t, note.name).getByRole('rowheader')).toContainText(t('attachment:fromComment'));
        // Someone else's comment: a viewer may reply, not edit, delete or attach.
        if (!commentA) throw new Error('no comment of A');
        const aOnC = await articleOf(viewerPage, commentA, managerA);
        await expect(aOnC.getByRole('button', { name: t('comment:item.reply'), exact: true })).toBeVisible();
        for (const key of ['comment:item.edit', 'comment:item.delete', 'attachment:upload.commentButton'] as const) {
          await expect(aOnC.getByRole('button', { name: t(key), exact: true })).toHaveCount(0);
        }
        await checkScreen(viewerPage, 'task comments and attachments (viewer)');

        // AC-228: the server refuses a viewer's task upload anyway — nothing is stored.
        const forced = await uploadProblem(viewerPage.request, `/tasks/${task.id}/attachments`, textFile('강행.txt', 'x'), 403);
        expect(forced.code).toBe('ACCESS_DENIED');
        expect((await taskAttachments(viewerPage.request, task.id)).map((attachment) => attachment.fileName)).toEqual([
          note.name,
          pdf.name,
          png.name,
        ]);
      });

      await test.step('A deletes the comment: a placeholder keeps its place and its reply, and its file leaves every list', async () => {
        if (!commentA || !replyB || !pdfAttachment) throw new Error('missing data of earlier steps');
        await page.reload();
        const article = await articleOf(page, commentA, managerA);
        await article.getByRole('button', { name: t('comment:item.delete'), exact: true }).click();
        const confirm = page.getByRole('dialog', { name: t('comment:delete.title') });
        await expect(confirm).toContainText(t('comment:delete.description'));
        await checkScreen(page, 'delete comment dialog');
        const deleted = await apiResponseTo(page, 'DELETE', `/api/v1/comments/${commentA.id}`, () =>
          confirm.getByRole('button', { name: t('comment:delete.confirm'), exact: true }).click(),
        );
        expect(deleted.status()).toBe(204);
        // The version goes in the query (contract deleteComment) — the one the screen had, after the edit.
        expect(new URL(deleted.url()).searchParams.get('version')).toBe(String(commentA.version));
        await expect(page.getByRole('alert').filter({ hasText: t('comment:removed') })).toBeVisible();

        const section = commentsOf(page, t);
        const placeholder = section.getByRole('article', { name: t('comment:item.deletedLabel'), exact: true });
        await expect(placeholder).toHaveText(t('comment:item.deleted'));
        await expect(placeholder).toBeFocused();
        await expect(placeholder.getByRole('button')).toHaveCount(0);
        const replies = section.getByRole('list', { name: t('comment:list.deletedRepliesLabel'), exact: true });
        await expect(
          replies.getByRole('article', {
            name: t('comment:item.replyLabel', {
              author: memberB.displayName,
              time: await shownDateTime(page, replyB.createdAt, timeZone, lang),
            }),
            exact: true,
          }),
        ).toContainText(replyBody);
        await expect(section).not.toContainText(editedBody);
        await expect(page.getByRole('link', { name: pdf.name, exact: true })).toHaveCount(0);
        await expect(attachmentsOf(page, t).getByText(t('attachment:count', { count: 2 }), { exact: true })).toBeVisible();
        await checkScreen(page, 'comments after a deletion');

        // AC-206: the placeholder keeps its place with no text and no files; the reply stays under it.
        const thread = (await taskComments(page.request, task.id)).items.find((item) => item.id === commentA?.id);
        expect(thread).toMatchObject({ deleted: true, body: null, attachments: [] });
        expect(thread?.replies.map((r) => ({ id: r.id, body: r.body }))).toEqual([{ id: replyB.id, body: replyBody }]);
        expect((await taskAttachments(page.request, task.id)).map((attachment) => attachment.fileName)).toEqual([
          note.name,
          png.name,
        ]);
        // A deleted file is gone for everyone — its uploader included.
        expect((await apiGetProblem(page.request, `/attachments/${pdfAttachment.id}/download`, 404)).code).toBe(
          'RESOURCE_NOT_FOUND',
        );
      });

      await test.step('the activity history names the files added and removed, never a comment\'s text', async () => {
        await commentsOf(page, t).getByRole('tab', { name: t('comment:tabs.activity'), exact: true }).click();
        await expect(page).toHaveURL(/[?&]tab=activity(&|$)/);
        const history = page.getByRole('list', { name: t('activity:listLabel'), exact: true });
        for (const text of [
          t('activity:type.ATTACHMENT_ADDED', { fileName: png.name }),
          t('activity:type.ATTACHMENT_ADDED', { fileName: pdf.name }),
          t('activity:type.ATTACHMENT_ADDED', { fileName: note.name }),
          t('activity:type.ATTACHMENT_DELETED', { fileName: pdf.name }),
          t('activity:type.CREATED'),
        ]) {
          await expect(history).toContainText(text);
        }
        for (const body of [firstBody, editedBody, replyBody, viewerBody]) {
          await expect(history).not.toContainText(body);
        }
        await checkScreen(page, 'activity history tab');

        const activities = await taskActivities(page.request, task.id);
        expect(
          activities
            .filter((activity) => activity.type === 'ATTACHMENT_ADDED' || activity.type === 'ATTACHMENT_DELETED')
            .map((activity) => activity.type),
        ).toEqual(['ATTACHMENT_DELETED', 'ATTACHMENT_ADDED', 'ATTACHMENT_ADDED', 'ATTACHMENT_ADDED']);
        expect(activities.at(-1)?.type).toBe('CREATED');
        // D-046: a comment's text is never copied into the history.
        const stored = JSON.stringify(activities);
        for (const body of [firstBody, editedBody, replyBody, viewerBody]) {
          expect(stored).not.toContain(body);
        }
        expect(dialogs, 'no dialog opened in any browser (AC-203)').toEqual([]);
      });
    },
  );

  test(
    'E2E-10 a long thread shows its first five replies and the rest on request, by keyboard (response cap — D-080)',
    { tag: ['@E2E-10', '@AC-202'] },
    async ({ page, t, lang }, testInfo) => {
      const timeZone = testInfo.project.use.timezoneId ?? 'Asia/Seoul';
      const owner = newAccount('10', testInfo, '긴 스레드');
      await register(page.request, owner, { locale: lang, timeZone });
      const workspace = await createTeamWorkspace(page.request, `E2E-10 long thread ${owner.suffix}`);
      const project = await createProject(page.request, { workspaceId: workspace.id, name: `긴 스레드 ${owner.suffix}` });
      const task = await createTask(page.request, project.id, { title: `답글이 많은 안건 ${owner.suffix}` });
      const parent = await createComment(page.request, task.id, `의견을 모읍니다 ${owner.suffix}`);
      const replies: Comment[] = [];
      for (let n = 1; n <= 7; n += 1) {
        replies.push(await createComment(page.request, task.id, `${n}번째 의견 ${owner.suffix}`, parent.id));
      }
      const repliesList = commentsOf(page, t).getByRole('list', {
        name: t('comment:list.repliesLabel', { author: owner.displayName }),
        exact: true,
      });
      const moreButton = commentsOf(page, t).getByRole('button', {
        name: t('comment:list.moreReplies', { count: 2 }),
        exact: true,
      });

      await test.step('the page carries the first five replies and the full count — the server\'s response cap', async () => {
        const [thread] = (await taskComments(page.request, task.id)).items;
        expect(thread?.replies.map((reply) => reply.id)).toEqual(replies.slice(0, 5).map((reply) => reply.id));
        expect(thread?.replyCount).toBe(7);
      });

      await test.step('five replies and "2 more" are shown; Enter loads the rest in order and focuses the sixth', async () => {
        await page.goto(`/tasks/${task.id}`);
        await expect(repliesList.getByRole('article')).toHaveCount(5);
        await expect(moreButton).toBeVisible();
        await checkScreen(page, 'a long comment thread (first replies)');
        await moreButton.focus();
        const loaded = await apiResponseTo(page, 'GET', `/api/v1/comments/${parent.id}/replies`, () =>
          page.keyboard.press('Enter'),
        );
        expect(loaded.status()).toBe(200);
        await expect(repliesList.getByRole('article')).toHaveCount(7);
        for (const [index, reply] of replies.entries()) {
          await expect(repliesList.getByRole('article').nth(index)).toContainText(reply.body ?? '');
        }
        await expect(moreButton).toHaveCount(0);
        await expect(repliesList.getByRole('article').nth(5)).toBeFocused();
        await checkScreen(page, 'a long comment thread (every reply)');
      });
    },
  );
});

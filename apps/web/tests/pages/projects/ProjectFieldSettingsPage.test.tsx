import { act, screen, waitFor, within } from '@testing-library/react';
import { userEvent } from '@testing-library/user-event';
import { beforeEach, describe, expect, it } from 'vitest';

import type { components } from '@/api/generated/schema';
import { changeLanguage } from '@/i18n/i18n';

import { installCustomFields } from '../../support/fake-custom-fields';
import { installFakeApi, json, problem } from '../../support/fake-api';
import {
  customField,
  FIELD_IDS,
  fieldsOfEveryType,
  OPTION_IDS,
  PERSONAL_WORKSPACE,
  project,
  PROJECT_ID,
  teamWorkspace,
  USER,
} from '../../support/fixtures';
import { renderRoute } from '../../test-utils';

type Project = components['schemas']['Project'];
type CustomFieldDefinition = components['schemas']['CustomFieldDefinition'];
type CurrentUser = components['schemas']['CurrentUser'];

const PATH = `/projects/${PROJECT_ID}/settings/fields`;

/** summary (TEXT), points (NUMBER), stage (SINGLE_SELECT with 기획·개발·출시) and an archived field. */
function settingsFields(): CustomFieldDefinition[] {
  const every = fieldsOfEveryType();
  const pick = (fieldKey: string) => {
    const found = every.find((field) => field.fieldKey === fieldKey);
    if (!found) {
      throw new Error(fieldKey);
    }
    return found;
  };
  return [
    { ...pick('summary'), position: 0 },
    { ...pick('points'), position: 1 },
    { ...pick('stage'), position: 2 },
    customField({
      id: FIELD_IDS.archived,
      fieldKey: 'legacy_code',
      name: '옛 코드',
      archived: true,
      archivedAt: '2026-10-30T00:00:00Z',
      version: 2,
    }),
  ];
}

interface Setup {
  shown?: Project;
  fields?: CustomFieldDefinition[];
  account?: CurrentUser;
}

async function openSettings({ shown = project(), fields = settingsFields(), account = USER }: Setup = {}) {
  const api = installFakeApi({ user: account, workspaces: [PERSONAL_WORKSPACE, teamWorkspace()] });
  const server = installCustomFields(api, { fields });
  api.on('GET', '/projects/:projectId', json(shown));
  const view = renderRoute(PATH);
  const title = account.locale === 'en' ? 'Custom field settings' : '사용자 정의 필드 설정';
  await screen.findByRole('heading', { level: 1, name: title });
  const region = screen.getByRole('region', { name: account.locale === 'en' ? 'Fields' : '필드' });
  return { api, server, region, ...view, user: userEvent.setup() };
}

async function fieldTable(region: HTMLElement) {
  return within(region).findByRole('table', { name: '사용자 정의 필드 목록' });
}

function rowNames(table: HTMLElement): string[] {
  return within(table)
    .getAllByRole('rowheader')
    .map((header) => header.textContent ?? '');
}

function rowOf(table: HTMLElement, name: string): HTMLElement {
  const row = within(table).getByRole('rowheader', { name }).closest('tr');
  if (!row) {
    throw new Error(`No row for ${name}`);
  }
  return row;
}

describe('custom field settings (SCR-13, FR-162~167)', () => {
  beforeEach(async () => {
    await changeLanguage('ko');
  });

  it('lists the fields — archived ones after the active ones — with key, type, required and state', async () => {
    const { api, region } = await openSettings();
    const table = await fieldTable(region);

    expect(rowNames(table)).toEqual(['요약', '스토리 포인트', '단계', '옛 코드']);
    expect(rowOf(table, '요약')).toHaveTextContent('summary');
    expect(rowOf(table, '스토리 포인트')).toHaveTextContent('숫자');
    expect(rowOf(table, '단계')).toHaveTextContent('단일 선택');
    expect(rowOf(table, '요약')).toHaveTextContent('선택');
    expect(rowOf(table, '옛 코드')).toHaveTextContent('보관됨');
    expect(region).toHaveTextContent('활성 3개 · 보관 1개');
    expect(api.callsTo('GET', '/projects/:projectId/custom-fields')[0]?.query.get('includeArchived')).toBe('true');
    expect(document.title).toBe('사용자 정의 필드 설정 · TaskFlow');
  });

  it('adds a field: checks the key format first, then shows a duplicate key at the key input (FR-163, AC-162)', async () => {
    const { api, region, user } = await openSettings();
    const table = await fieldTable(region);
    await user.click(within(region).getByRole('button', { name: '필드 추가' }));
    const dialog = await screen.findByRole('dialog', { name: '필드 추가' });
    const fieldKey = within(dialog).getByRole('textbox', { name: '키' });

    await user.type(within(dialog).getByRole('textbox', { name: '이름' }), '스토리 설명');
    await user.type(fieldKey, 'Story-Points');
    await user.click(within(dialog).getByRole('button', { name: '추가' }));
    await waitFor(() =>
      expect(fieldKey).toHaveAccessibleDescription(
        expect.stringContaining('키는 영문 소문자로 시작하고 소문자·숫자·밑줄(_)만 써서 2~50자로 입력하세요.'),
      ),
    );
    expect(api.callsTo('POST', '/projects/:projectId/custom-fields')).toHaveLength(0);

    // The key of an archived field cannot be used again either (409 CUSTOM_FIELD_KEY_DUPLICATE).
    await user.clear(fieldKey);
    await user.type(fieldKey, 'legacy_code');
    await user.click(within(dialog).getByRole('button', { name: '추가' }));
    await waitFor(() =>
      expect(fieldKey).toHaveAccessibleDescription(
        expect.stringContaining('같은 키를 쓰는 필드가 이미 있습니다(보관된 필드 포함).'),
      ),
    );
    expect(fieldKey).toHaveFocus();

    await user.clear(fieldKey);
    await user.type(fieldKey, 'story_desc');
    await user.click(within(dialog).getByRole('checkbox', { name: '필수 입력' }));
    await user.click(within(dialog).getByRole('checkbox', { name: '여러 줄 입력' }));
    await user.click(within(dialog).getByRole('button', { name: '추가' }));

    expect(await screen.findByText("'스토리 설명' 필드를 추가했습니다.")).toBeInTheDocument();
    expect(api.callsTo('POST', '/projects/:projectId/custom-fields').at(-1)?.body).toEqual({
      fieldKey: 'story_desc',
      name: '스토리 설명',
      fieldType: 'TEXT',
      required: true,
      settings: { multiline: true },
    });
    await waitFor(() => expect(rowNames(table)).toEqual(['요약', '스토리 포인트', '단계', '스토리 설명', '옛 코드']));
  });

  it('adds a single-choice field with its first options, and a number field with a display precision', async () => {
    const { api, region, user } = await openSettings();
    await fieldTable(region);
    await user.click(within(region).getByRole('button', { name: '필드 추가' }));
    let dialog = await screen.findByRole('dialog', { name: '필드 추가' });
    await user.type(within(dialog).getByRole('textbox', { name: '이름' }), '우선 영역');
    await user.type(within(dialog).getByRole('textbox', { name: '키' }), 'area');
    await user.click(within(dialog).getByRole('combobox', { name: '유형' }));
    await user.click(await screen.findByRole('option', { name: '단일 선택' }));
    for (let index = 0; index < 3; index += 1) {
      await user.click(within(dialog).getByRole('button', { name: '옵션 추가' }));
    }
    // The new row's input takes the focus.
    expect(within(dialog).getByRole('textbox', { name: '옵션 3' })).toHaveFocus();
    await user.type(within(dialog).getByRole('textbox', { name: '옵션 1' }), '앱');
    await user.type(within(dialog).getByRole('textbox', { name: '옵션 2' }), '웹');
    await user.click(within(dialog).getByRole('button', { name: '추가' }));
    await waitFor(() =>
      expect(within(dialog).getByRole('textbox', { name: '옵션 3' })).toHaveAccessibleDescription('옵션 이름을 입력하세요.'),
    );
    await user.click(within(dialog).getByRole('button', { name: '옵션 3 삭제' }));
    await user.click(within(dialog).getByRole('button', { name: '추가' }));

    await screen.findByText("'우선 영역' 필드를 추가했습니다.");
    expect(api.callsTo('POST', '/projects/:projectId/custom-fields').at(-1)?.body).toEqual({
      fieldKey: 'area',
      name: '우선 영역',
      fieldType: 'SINGLE_SELECT',
      required: false,
      options: [{ label: '앱' }, { label: '웹' }],
    });

    await user.click(within(region).getByRole('button', { name: '필드 추가' }));
    dialog = await screen.findByRole('dialog', { name: '필드 추가' });
    await user.type(within(dialog).getByRole('textbox', { name: '이름' }), '예산');
    await user.type(within(dialog).getByRole('textbox', { name: '키' }), 'budget');
    await user.click(within(dialog).getByRole('combobox', { name: '유형' }));
    await user.click(await screen.findByRole('option', { name: '숫자' }));
    expect(within(dialog).queryByRole('button', { name: '옵션 추가' })).not.toBeInTheDocument();
    await user.click(within(dialog).getByRole('combobox', { name: '표시 소수 자릿수' }));
    await user.click(await screen.findByRole('option', { name: '소수 2자리' }));
    await user.click(within(dialog).getByRole('button', { name: '추가' }));

    await screen.findByText("'예산' 필드를 추가했습니다.");
    expect(api.callsTo('POST', '/projects/:projectId/custom-fields').at(-1)?.body).toEqual({
      fieldKey: 'budget',
      name: '예산',
      fieldType: 'NUMBER',
      required: false,
      settings: { decimalPlaces: 2 },
    });
  });

  it('edits name and "required" with the field version; key and type are shown, never offered (FR-164)', async () => {
    const { api, region, user } = await openSettings();
    const table = await fieldTable(region);

    await user.click(within(rowOf(table, '요약')).getByRole('button', { name: "'요약' 수정" }));
    const dialog = await screen.findByRole('dialog', { name: '필드 수정' });
    expect(dialog).toHaveTextContent('키: summary');
    expect(dialog).toHaveTextContent('유형: 텍스트');
    expect(within(dialog).queryByRole('textbox', { name: '키' })).not.toBeInTheDocument();
    expect(within(dialog).queryByRole('combobox', { name: '유형' })).not.toBeInTheDocument();
    const name = within(dialog).getByRole('textbox', { name: '이름' });
    await user.clear(name);
    await user.type(name, '한 줄 요약');
    await user.click(within(dialog).getByRole('checkbox', { name: '필수 입력' }));
    await user.click(within(dialog).getByRole('button', { name: '저장' }));

    expect(await screen.findByText("'한 줄 요약' 필드를 저장했습니다.")).toBeInTheDocument();
    expect(api.callsTo('PATCH', '/custom-fields/:fieldId')[0]?.body).toEqual({
      version: 0,
      name: '한 줄 요약',
      required: true,
    });
    await waitFor(() => expect(rowNames(table)[0]).toBe('한 줄 요약'));
    expect(rowOf(table, '한 줄 요약')).toHaveTextContent('필수');
  });

  it('on 409 shows the latest fields, then re-applies the edit on the new version only when asked', async () => {
    const { api, server, region, user } = await openSettings();
    const table = await fieldTable(region);
    await user.click(within(rowOf(table, '요약')).getByRole('button', { name: "'요약' 수정" }));
    const dialog = await screen.findByRole('dialog', { name: '필드 수정' });
    // Another manager made it required meanwhile.
    server.byKey('summary').required = true;
    server.byKey('summary').version = 1;

    const name = within(dialog).getByRole('textbox', { name: '이름' });
    await user.clear(name);
    await user.type(name, '한 줄 요약');
    await user.click(within(dialog).getByRole('button', { name: '저장' }));

    expect(await screen.findByRole('dialog', { name: '다른 곳에서 먼저 변경되었습니다' })).toBeInTheDocument();
    await waitFor(() => expect(rowOf(table, '요약')).toHaveTextContent('필수'));
    await user.click(screen.getByRole('button', { name: '내 변경 다시 적용' }));

    await screen.findByText("'한 줄 요약' 필드를 저장했습니다.");
    expect(api.callsTo('PATCH', '/custom-fields/:fieldId').map((call) => call.body)).toEqual([
      { version: 0, name: '한 줄 요약' },
      { version: 1, name: '한 줄 요약' },
    ]);
  });

  it('orders fields with the keyboard and keeps the focus on the moved row', async () => {
    const { api, region, user } = await openSettings();
    const table = await fieldTable(region);
    const down = within(rowOf(table, '요약')).getByRole('button', { name: "'요약' 아래로" });

    act(() => down.focus());
    await user.keyboard('{Enter}');

    expect(await screen.findByText("'요약' 필드를 2번째로 옮겼습니다.")).toBeInTheDocument();
    expect(api.callsTo('PATCH', '/custom-fields/:fieldId')[0]?.body).toEqual({ version: 0, position: 1 });
    await waitFor(() => expect(rowNames(table)).toEqual(['스토리 포인트', '요약', '단계', '옛 코드']));
    await waitFor(() =>
      expect(within(rowOf(table, '요약')).getByRole('button', { name: "'요약' 아래로" })).toHaveFocus(),
    );
    // Archived fields are not ordered.
    expect(within(rowOf(table, '옛 코드')).queryByRole('button', { name: /위로|아래로/ })).not.toBeInTheDocument();
  });

  it('archives a field after a confirmation and restores it — values are kept either way (FR-166, FR-167)', async () => {
    const { api, region, user } = await openSettings();
    const table = await fieldTable(region);

    await user.click(within(rowOf(table, '요약')).getByRole('button', { name: "'요약' 보관" }));
    const dialog = await screen.findByRole('dialog', { name: '필드 보관' });
    expect(dialog).toHaveTextContent("'요약' 필드를 보관할까요?");
    expect(dialog).toHaveTextContent('저장된 값은 지워지지 않으며 복원하면 다시 보입니다.');
    await user.click(within(dialog).getByRole('button', { name: '보관' }));

    expect(await screen.findByText("'요약' 필드를 보관했습니다.")).toBeInTheDocument();
    expect(api.callsTo('POST', '/custom-fields/:fieldId/archive')[0]?.body).toEqual({ version: 0 });
    await waitFor(() => expect(rowNames(table)).toEqual(['스토리 포인트', '단계', '요약', '옛 코드']));
    const restore = within(rowOf(table, '요약')).getByRole('button', { name: "'요약' 복원" });
    await waitFor(() => expect(restore).toHaveFocus());

    await user.click(restore);
    expect(await screen.findByText("'요약' 필드를 복원했습니다.")).toBeInTheDocument();
    expect(api.callsTo('POST', '/custom-fields/:fieldId/restore')[0]?.body).toEqual({ version: 1 });
    await waitFor(() => expect(rowOf(table, '요약')).toHaveTextContent('활성'));
  });

  it('explains the limit of 50 active fields (D-021a, AC-163)', async () => {
    const fifty = Array.from({ length: 50 }, (_, index) =>
      customField({
        id: `0192f5d0-0000-7000-8000-${String(600 + index).padStart(12, '0')}`,
        fieldKey: `field_${index}`,
        name: `필드 ${index + 1}`,
        position: index,
      }),
    );
    const archived = customField({
      id: FIELD_IDS.archived,
      fieldKey: 'legacy_code',
      name: '옛 코드',
      archived: true,
      archivedAt: '2026-10-30T00:00:00Z',
    });
    const { region } = await openSettings({ fields: [...fifty, archived] });
    const table = await fieldTable(region);

    expect(within(region).getByRole('button', { name: '필드 추가' })).toBeDisabled();
    expect(region).toHaveTextContent('활성 필드는 프로젝트당 최대 50개입니다.');
    expect(within(rowOf(table, '옛 코드')).getByRole('button', { name: "'옛 코드' 복원" })).toBeDisabled();
  });

  it('says why a restore was refused (422 LIMIT_EXCEEDED) and shows the fields as they are now', async () => {
    const { api, region, user } = await openSettings();
    const table = await fieldTable(region);
    api.on('POST', '/custom-fields/:fieldId/restore', problem(422, 'LIMIT_EXCEEDED'));
    const loads = api.callsTo('GET', '/projects/:projectId/custom-fields').length;

    await user.click(within(rowOf(table, '옛 코드')).getByRole('button', { name: "'옛 코드' 복원" }));

    expect(await screen.findByText('활성 필드는 프로젝트당 최대 50개입니다. 먼저 필드 하나를 보관하세요.')).toBeInTheDocument();
    await waitFor(() =>
      expect(api.callsTo('GET', '/projects/:projectId/custom-fields').length).toBeGreaterThan(loads),
    );
  });

  it('is read-only for a MEMBER (AC-173); the options can still be looked at', async () => {
    const { region, user } = await openSettings({ shown: project({ myRole: 'MEMBER' }) });
    const table = await fieldTable(region);

    expect(region).toHaveTextContent('필드 설정은 프로젝트 관리자만 바꿀 수 있습니다.');
    expect(within(region).queryByRole('button', { name: '필드 추가' })).not.toBeInTheDocument();
    expect(within(table).queryByRole('button', { name: /수정|보관|복원|위로|아래로/ })).not.toBeInTheDocument();

    await user.click(within(rowOf(table, '단계')).getByRole('button', { name: "'단계' 옵션" }));
    const options = await screen.findByRole('region', { name: "'단계' 옵션" });
    expect(within(options).getAllByRole('rowheader').map((header) => header.textContent)).toEqual(['기획', '개발', '출시']);
    expect(within(options).queryByRole('button', { name: '옵션 추가' })).not.toBeInTheDocument();
  });

  it('shows "not found or no access" for a project I cannot read (D-010)', async () => {
    const api = installFakeApi();
    api.on('GET', '/projects/:projectId', problem(404, 'RESOURCE_NOT_FOUND'));
    renderRoute(PATH);

    expect(
      await screen.findByRole('heading', { level: 1, name: '찾을 수 없거나 접근 권한이 없습니다' }),
    ).toBeInTheDocument();
    expect(screen.queryByRole('table')).not.toBeInTheDocument();
  });
});

describe('options of a select field (FR-165, AC-165)', () => {
  beforeEach(async () => {
    await changeLanguage('ko');
  });

  async function openOptions(setup: Setup = {}) {
    const opened = await openSettings(setup);
    const table = await fieldTable(opened.region);
    await opened.user.click(within(rowOf(table, '단계')).getByRole('button', { name: "'단계' 옵션" }));
    const section = await screen.findByRole('region', { name: "'단계' 옵션" });
    const options = within(section).getByRole('table', { name: "'단계' 옵션 목록" });
    return { ...opened, table, section, options };
  }

  it('opens below the table with the focus on its heading, and returns the focus when closed', async () => {
    const { section, table, user } = await openOptions();

    await waitFor(() => expect(screen.getByRole('heading', { name: "'단계' 옵션" })).toHaveFocus());
    expect(within(rowOf(table, '단계')).getByRole('button', { name: "'단계' 옵션" })).toHaveAttribute(
      'aria-expanded',
      'true',
    );
    await user.click(within(section).getByRole('button', { name: '옵션 닫기' }));

    expect(screen.queryByRole('region', { name: "'단계' 옵션" })).not.toBeInTheDocument();
    expect(within(rowOf(table, '단계')).getByRole('button', { name: "'단계' 옵션" })).toHaveFocus();
  });

  it('points aria-controls at the open options region — axe aria-valid-attr-value (E2E-05)', async () => {
    const { section, table } = await openOptions();

    const toggle = within(rowOf(table, '단계')).getByRole('button', { name: "'단계' 옵션" });
    const controlled = toggle.getAttribute('aria-controls');
    expect(controlled).toBeTruthy();
    // The id must name an element that exists — the region itself, not just its heading.
    expect(document.getElementById(controlled ?? '')).toBe(section);
  });

  it('adds, renames, orders and archives options, each with its own version', async () => {
    const { api, section, options, user } = await openOptions();

    await user.click(within(section).getByRole('button', { name: '옵션 추가' }));
    let dialog = await screen.findByRole('dialog', { name: "'단계'에 옵션 추가" });
    await user.type(within(dialog).getByRole('textbox', { name: '옵션 이름' }), '검수');
    await user.type(within(dialog).getByRole('textbox', { name: '색(선택)' }), '#2f9e44');
    await user.click(within(dialog).getByRole('button', { name: '추가' }));
    expect(await screen.findByText("옵션 '검수'을(를) 추가했습니다.")).toBeInTheDocument();
    expect(api.callsTo('POST', '/custom-fields/:fieldId/options')[0]?.body).toEqual({ label: '검수', color: '#2f9e44' });
    await waitFor(() => expect(within(options).getAllByRole('rowheader')).toHaveLength(4));

    await user.click(within(options).getByRole('button', { name: "옵션 '기획' 수정" }));
    dialog = await screen.findByRole('dialog', { name: '옵션 수정' });
    const label = within(dialog).getByRole('textbox', { name: '옵션 이름' });
    await user.clear(label);
    await user.type(label, '계획');
    await user.click(within(dialog).getByRole('button', { name: '저장' }));
    expect(await screen.findByText("옵션 '계획'을(를) 저장했습니다.")).toBeInTheDocument();
    expect(api.callsTo('PATCH', '/custom-field-options/:optionId')[0]?.body).toEqual({ version: 0, label: '계획' });

    await user.click(within(options).getByRole('button', { name: "옵션 '개발' 아래로" }));
    expect(await screen.findByText("옵션 '개발'을(를) 3번째로 옮겼습니다.")).toBeInTheDocument();
    expect(api.callsTo('PATCH', '/custom-field-options/:optionId')[1]?.body).toEqual({ version: 0, position: 2 });
    await waitFor(() =>
      expect(within(options).getAllByRole('rowheader').map((header) => header.textContent)).toEqual([
        '계획',
        '출시',
        '개발',
        '검수',
      ]),
    );

    await user.click(within(options).getByRole('button', { name: "옵션 '출시' 보관" }));
    dialog = await screen.findByRole('dialog', { name: '옵션 보관' });
    expect(dialog).toHaveTextContent('보관한 옵션은 되돌릴 수 없습니다.');
    await user.click(within(dialog).getByRole('button', { name: '보관' }));
    expect(await screen.findByText("옵션 '출시'을(를) 보관했습니다.")).toBeInTheDocument();
    expect(api.callsTo('POST', '/custom-field-options/:optionId/archive')[0]?.path).toBe(
      `/custom-field-options/${OPTION_IDS.launch}/archive`,
    );
    await waitFor(() =>
      expect(within(options).getAllByRole('rowheader').map((header) => header.textContent)).toEqual([
        '계획',
        '개발',
        '검수',
        '출시',
      ]),
    );
    const archivedRow = within(options).getByRole('rowheader', { name: '출시' }).closest('tr') as HTMLElement;
    expect(archivedRow).toHaveTextContent('보관됨');
    // An archived option keeps its name and can still be renamed, but not ordered or archived again.
    expect(within(archivedRow).getByRole('button', { name: "옵션 '출시' 수정" })).toBeInTheDocument();
    expect(within(archivedRow).queryByRole('button', { name: /보관|위로|아래로/ })).not.toBeInTheDocument();
  });

  it('keeps the options of an archived field read-only — it is restored first (CUSTOM_FIELD_ARCHIVED)', async () => {
    const fields = settingsFields().map((field) =>
      field.fieldKey === 'stage' ? { ...field, archived: true, archivedAt: '2026-10-30T00:00:00Z' } : field,
    );
    const { section, options } = await openOptions({ fields });

    expect(section).toHaveTextContent('보관된 필드의 옵션은 바꿀 수 없습니다. 먼저 필드를 복원하세요.');
    expect(within(section).queryByRole('button', { name: '옵션 추가' })).not.toBeInTheDocument();
    expect(within(options).queryByRole('button')).not.toBeInTheDocument();
  });
});

describe('custom field settings in English', () => {
  beforeEach(async () => {
    await changeLanguage('en');
  });

  it('translates the screen; field names stay as they were written', async () => {
    const { region } = await openSettings({ account: { ...USER, locale: 'en' } });

    const table = await within(region).findByRole('table', { name: 'Custom fields' });
    expect(within(table).getAllByRole('rowheader').map((header) => header.textContent)).toEqual([
      '요약',
      '스토리 포인트',
      '단계',
      '옛 코드',
    ]);
    expect(table).toHaveTextContent('Single choice');
    expect(within(region).getByRole('button', { name: 'Add field' })).toBeInTheDocument();
  });
});

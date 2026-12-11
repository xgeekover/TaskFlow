/**
 * Demo data for the README GIFs (README-01): a small fictional team, seeded through the API helpers of e2e/support into
 * the E2E database only (`taskflow_e2e`, recreated by the launcher before and after — D-058). Fictional people on
 * example.com, no real data. Seeded once per E2E API launch: a later capture spec finds the data by signing in as Alex.
 *
 * - People: Alex Kim (the viewer — owner of the team workspace), Jordan Lee (admin), Sam Park (member) and Riley Choi
 *   (registered, not yet a member — the workspace GIF adds them live).
 * - Team workspace "Northwind Studio" with two projects, "Website Relaunch" (a three-level WBS, start and due dates
 *   over six weeks around today, dependencies, two milestones, a select and a number custom field, comments, an
 *   attachment) and "Mobile App v2" (a smaller plan); Jordan and Sam create and comment on Alex's tasks, so Alex has
 *   notifications. Alex's personal Todo holds a few tasks of its own.
 * - Wiki of the team workspace: a page tree (Team handbook → Onboarding, Release process → Release checklist; Meeting
 *   notes) with headings, lists, a table and a code block.
 */
import type { APIRequestContext } from '@playwright/test';

import {
  addDependency,
  addProjectMember,
  addWorkspaceMember,
  apiPatch,
  createComment,
  createCustomField,
  createMilestone,
  createProject,
  createTask,
  createTeamWorkspace,
  createWikiPage,
  currentUser,
  type CurrentUser,
  getTask,
  linkMilestoneTasks,
  type Project,
  register,
  replaceWikiPageContent,
  type Task,
  TEST_PASSWORD,
  uploadAttachment,
  type WikiDocument,
  type WorkflowStatus,
  workflowStatuses,
  type Workspace,
  workspaceProjects,
  workspaces,
} from '../support/api';
import { addDays } from '../support/ui';
import { encodePng } from './gif';

export type PersonKey = 'alex' | 'jordan' | 'sam' | 'riley';

export interface DemoPerson {
  displayName: string;
  email: string;
}

export const PEOPLE: Record<PersonKey, DemoPerson> = {
  alex: { displayName: 'Alex Kim', email: 'alex.kim@example.com' },
  jordan: { displayName: 'Jordan Lee', email: 'jordan.lee@example.com' },
  sam: { displayName: 'Sam Park', email: 'sam.park@example.com' },
  riley: { displayName: 'Riley Choi', email: 'riley.choi@example.com' },
};
/** The demo accounts' password (the suite's test password — typed into a masked field, never shown). */
export const DEMO_PASSWORD = TEST_PASSWORD;
export const DEMO_TIME_ZONE = 'America/New_York';
export const TEAM_NAME = 'Northwind Studio';
export const WEBSITE = 'Website Relaunch';
export const MOBILE = 'Mobile App v2';

export interface Demo {
  people: Record<PersonKey, CurrentUser>;
  team: Workspace;
  website: Project;
  mobile: Project;
  personalTodo: Project;
}

type Category = WorkflowStatus['category'];

/** Signs the request context in (contract `login`); the status (200, or 401 when the account does not exist). */
async function signIn(request: APIRequestContext, email: string): Promise<number> {
  const csrf = (await (await request.get('/api/v1/auth/csrf')).json()) as { headerName: string; token: string };
  const response = await request.post('/api/v1/auth/login', {
    headers: { [csrf.headerName]: csrf.token },
    data: { email, password: DEMO_PASSWORD },
  });
  return response.status();
}

/** A demo person's own API client, signed in (registered first when `create`). */
async function personClient(
  newApi: () => Promise<APIRequestContext>,
  key: PersonKey,
  create: boolean,
): Promise<APIRequestContext> {
  const request = await newApi();
  const person = PEOPLE[key];
  if (create) {
    await register(
      request,
      { email: person.email, password: DEMO_PASSWORD, displayName: person.displayName, suffix: key },
      { locale: 'en', timeZone: DEMO_TIME_ZONE },
    );
  } else if ((await signIn(request, person.email)) !== 200) {
    throw new Error(`${person.email} cannot sign in`);
  }
  return request;
}

/** A flat-colour block, `[x0, y0, x1, y1, 0xRRGGBB]` (x1/y1 exclusive); later blocks paint over earlier ones. */
export type FlatBlock = [number, number, number, number, number];

/**
 * A PNG drawn from flat-colour blocks — the demo pictures are drawn here, no binary fixture in the repository. Flat
 * colours only, so the GIF palette shows them exactly (a gradient bands).
 */
export function flatPng(width: number, height: number, blocks: readonly FlatBlock[]): Buffer {
  const data = new Uint8Array(width * height * 4);
  for (const [x0, y0, x1, y1, colour] of blocks) {
    for (let y = y0; y < y1; y += 1) {
      for (let x = x0; x < x1; x += 1) {
        const o = (y * width + x) * 4;
        data[o] = (colour >> 16) & 0xff;
        data[o + 1] = (colour >> 8) & 0xff;
        data[o + 2] = colour & 0xff;
        data[o + 3] = 255;
      }
    }
  }
  return encodePng({ width, height, data });
}

/** A small mock-up picture for the attachment: a hero banner (navigation bar, headline, subline, button, picture). */
function heroPng(): Buffer {
  return flatPng(320, 180, [
    [0, 0, 320, 180, 0x1971c2],
    [0, 0, 320, 22, 0x0b3d75],
    [16, 8, 52, 14, 0xffffff],
    [30, 46, 190, 62, 0xffffff],
    [30, 72, 170, 80, 0xa5d8ff],
    [30, 86, 150, 94, 0xa5d8ff],
    [30, 112, 104, 132, 0xfab005],
    [206, 40, 294, 142, 0x74c0fc],
    [222, 104, 278, 126, 0x0b3d75],
  ]);
}

const text = (value: string) => ({ type: 'text', text: value });
const paragraph = (value: string) => ({ type: 'paragraph', content: [text(value)] });
const heading = (level: number, value: string) => ({ type: 'heading', attrs: { level }, content: [text(value)] });
const bullets = (items: string[]) => ({
  type: 'bulletList',
  content: items.map((item) => ({ type: 'listItem', content: [paragraph(item)] })),
});
const table = (rows: string[][]) => ({
  type: 'table',
  content: rows.map((row, index) => ({
    type: 'tableRow',
    content: row.map((cell) => ({
      type: index === 0 ? 'tableHeader' : 'tableCell',
      attrs: { colspan: 1, rowspan: 1, colwidth: null },
      content: [paragraph(cell)],
    })),
  })),
});
const code = (language: string, value: string) => ({ type: 'codeBlock', attrs: { language }, content: [text(value)] });

function doc(...content: object[]): WikiDocument {
  return { type: 'doc', content } as unknown as WikiDocument;
}

async function lookUp(alex: APIRequestContext): Promise<Omit<Demo, 'people'> & { me: CurrentUser }> {
  const me = await currentUser(alex);
  const team = (await workspaces(alex)).find((workspace) => workspace.name === TEAM_NAME);
  if (!team) {
    throw new Error(`${TEAM_NAME} is missing`);
  }
  const projects = await workspaceProjects(alex, team.id);
  const website = projects.find((project) => project.name === WEBSITE);
  const mobile = projects.find((project) => project.name === MOBILE);
  const [personalTodo] = await workspaceProjects(alex, me.personalWorkspaceId);
  if (!website || !mobile || !personalTodo) {
    throw new Error('the demo projects are missing');
  }
  return { me, team, website, mobile, personalTodo };
}

/**
 * The demo data — seeded when Alex cannot sign in yet (a fresh `taskflow_e2e`), otherwise found. `newApi` makes a new
 * API client on the web origin (the `newApi` fixture of e2e/support/fixtures.ts); the clients are disposed by it.
 */
export async function demoData(newApi: () => Promise<APIRequestContext>): Promise<Demo> {
  const probe = await newApi();
  const seeded = (await signIn(probe, PEOPLE.alex.email)) === 200;
  if (!seeded) {
    await seed(newApi);
  }
  const alex = seeded ? probe : await personClient(newApi, 'alex', false);
  const found = await lookUp(alex);
  const people = { alex: found.me } as Record<PersonKey, CurrentUser>;
  for (const key of ['jordan', 'sam', 'riley'] as const) {
    people[key] = await currentUser(await personClient(newApi, key, false));
  }
  return { people, team: found.team, website: found.website, mobile: found.mobile, personalTodo: found.personalTodo };
}

interface PlannedTask {
  title: string;
  /** Children (one more WBS level). */
  children?: PlannedTask[];
  assignee?: PersonKey;
  /** Who creates it (default Jordan — so Alex is notified of the tasks assigned to them). */
  by?: PersonKey;
  /** Days from today. */
  start?: number;
  due?: number;
  category?: Category;
  priority?: 'LOW' | 'MEDIUM' | 'HIGH' | 'URGENT';
  description?: string;
}

const WEBSITE_PLAN: PlannedTask[] = [
  {
    title: 'Discovery',
    children: [
      { title: 'Stakeholder interviews', assignee: 'jordan', start: -24, due: -19, category: 'DONE' },
      { title: 'Competitor review', assignee: 'sam', start: -22, due: -17, category: 'DONE' },
      { title: 'Requirements sign-off', assignee: 'alex', start: -16, due: -14, category: 'DONE', priority: 'HIGH' },
    ],
  },
  {
    title: 'Design',
    children: [
      { title: 'Wireframes', assignee: 'sam', start: -13, due: -8, category: 'DONE' },
      {
        title: 'Visual design',
        children: [
          {
            title: 'Home page mock-up',
            assignee: 'alex',
            start: -7,
            due: -1,
            category: 'IN_PROGRESS',
            priority: 'HIGH',
            description: 'Hero, feature grid and the customer quotes. Two variants for the hero image.',
          },
          { title: 'Pricing page mock-up', assignee: 'alex', start: -2, due: 2, priority: 'MEDIUM' },
          { title: 'Style guide', assignee: 'sam', start: -9, due: -3, category: 'DONE' },
        ],
      },
      { title: 'Design review', assignee: 'alex', start: 3, due: 4, priority: 'HIGH' },
    ],
  },
  {
    title: 'Build',
    children: [
      { title: 'Front-end components', assignee: 'jordan', start: 5, due: 14, category: 'IN_PROGRESS' },
      { title: 'CMS integration', assignee: 'sam', start: 6, due: 16 },
      { title: 'Accessibility audit', assignee: 'alex', start: 15, due: 18, priority: 'MEDIUM' },
    ],
  },
  {
    title: 'Launch',
    children: [
      { title: 'Content migration', assignee: 'jordan', start: 12, due: 19 },
      { title: 'Go-live checklist', assignee: 'alex', start: 19, due: 21, priority: 'URGENT' },
    ],
  },
];

const MOBILE_PLAN: PlannedTask[] = [
  {
    title: 'Onboarding flow',
    children: [
      { title: 'Sign-up screens', assignee: 'alex', start: -4, due: 3, category: 'IN_PROGRESS', priority: 'HIGH' },
      { title: 'Push notification opt-in', assignee: 'sam', start: 2, due: 6 },
    ],
  },
  {
    title: 'Offline mode',
    children: [
      { title: 'Sync engine spike', assignee: 'jordan', start: -10, due: -2, category: 'DONE' },
      { title: 'Conflict resolution UI', assignee: 'alex', start: 6, due: 12 },
    ],
  },
  { title: 'Crash reporting setup', assignee: 'jordan', start: -14, due: -9, category: 'DONE' },
  { title: 'App store listing', assignee: 'sam', start: 18, due: 24 },
];

const PERSONAL_PLAN: PlannedTask[] = [
  { title: 'Prepare the sprint demo', by: 'alex', assignee: 'alex', due: 1, priority: 'HIGH' },
  { title: 'Read the design-system RFC', by: 'alex', assignee: 'alex', due: 3 },
  { title: 'Renew the conference ticket', by: 'alex', assignee: 'alex', due: -1 },
  { title: 'Submit the expense report', by: 'alex', assignee: 'alex', category: 'DONE' },
];

async function seed(newApi: () => Promise<APIRequestContext>): Promise<void> {
  const clients = {} as Record<PersonKey, APIRequestContext>;
  const users = {} as Record<PersonKey, CurrentUser>;
  for (const key of ['alex', 'jordan', 'sam', 'riley'] as const) {
    clients[key] = await personClient(newApi, key, true);
    users[key] = await currentUser(clients[key]);
  }
  const { alex, jordan, sam } = clients;
  const today = new Date().toISOString().slice(0, 10);
  const day = (offset: number | undefined) => (offset === undefined ? undefined : addDays(today, offset));

  const team = await createTeamWorkspace(alex, TEAM_NAME);
  await addWorkspaceMember(alex, team.id, PEOPLE.jordan.email, 'ADMIN');
  await addWorkspaceMember(alex, team.id, PEOPLE.sam.email, 'MEMBER');

  const plant = async (project: Project, plan: PlannedTask[]): Promise<Map<string, Task>> => {
    const statuses = await workflowStatuses(alex, project.id);
    const statusOf = (category: Category | undefined) =>
      (category ? statuses.find((status) => status.category === category) : statuses.find((status) => status.isDefault))!;
    const made = new Map<string, Task>();
    const walk = async (items: PlannedTask[], parent: Task | null) => {
      for (const item of items) {
        const creator = clients[item.by ?? (project.workspace.type === 'PERSONAL' ? 'alex' : 'jordan')];
        const task = await createTask(creator, project.id, {
          title: item.title,
          ...(item.description ? { description: item.description } : {}),
          ...(item.children ? {} : { statusId: statusOf(item.category).id }),
          ...(item.assignee ? { assigneeId: users[item.assignee].id } : {}),
          ...(item.priority ? { priority: item.priority } : {}),
          ...(item.start !== undefined ? { startDate: day(item.start) } : {}),
          ...(item.due !== undefined ? { dueDate: day(item.due) } : {}),
          ...(parent ? { parentTaskId: parent.id } : {}),
        });
        made.set(item.title, task);
        if (item.children) {
          await walk(item.children, task);
        }
      }
    };
    await walk(plan, null);
    return made;
  };

  // Website Relaunch: Jordan and Sam as members, a custom field pair, the plan, dependencies, milestones, talk.
  const website = await createProject(alex, {
    workspaceId: team.id,
    name: WEBSITE,
    description: 'New marketing site: discovery, design, build and launch by the end of next month.',
  });
  await addProjectMember(alex, website.id, users.jordan.id, 'MANAGER');
  await addProjectMember(alex, website.id, users.sam.id, 'MEMBER');
  const area = await createCustomField(alex, website.id, {
    fieldKey: 'area',
    name: 'Area',
    fieldType: 'SINGLE_SELECT',
    options: [
      { label: 'Design', color: '#be4bdb' },
      { label: 'Front-end', color: '#228be6' },
      { label: 'Content', color: '#40c057' },
    ],
  });
  const points = await createCustomField(alex, website.id, { fieldKey: 'story_points', name: 'Story points', fieldType: 'NUMBER' });
  const websiteTasks = await plant(website, WEBSITE_PLAN);
  const task = (map: Map<string, Task>, title: string) => {
    const found = map.get(title);
    if (!found) {
      throw new Error(`no task ${title}`);
    }
    return found;
  };
  const option = (label: string) => area.options.find((o) => o.label === label)!.id;
  const fieldValues: [string, string, number][] = [
    ['Home page mock-up', 'Design', 5],
    ['Pricing page mock-up', 'Design', 3],
    ['Front-end components', 'Front-end', 8],
    ['Accessibility audit', 'Front-end', 3],
    ['Content migration', 'Content', 5],
  ];
  for (const [title, label, value] of fieldValues) {
    const current = task(websiteTasks, title);
    const { version } = await getTask(jordan, current.id);
    await apiPatch(jordan, `/tasks/${current.id}`, {
      version,
      customFieldValues: [
        { fieldId: area.id, fieldType: 'SINGLE_SELECT', value: option(label) },
        { fieldId: points.id, fieldType: 'NUMBER', value },
      ],
    });
  }
  for (const [successor, predecessor] of [
    ['Home page mock-up', 'Wireframes'],
    ['Pricing page mock-up', 'Style guide'],
    ['Design review', 'Home page mock-up'],
    ['Front-end components', 'Design review'],
    ['Accessibility audit', 'Front-end components'],
    ['Go-live checklist', 'Content migration'],
  ] as const) {
    await addDependency(jordan, task(websiteTasks, successor).id, task(websiteTasks, predecessor).id);
  }
  const signOff = await createMilestone(alex, website.id, { name: 'Design sign-off', dueDate: day(4)! });
  await linkMilestoneTasks(alex, signOff.id, [task(websiteTasks, 'Design review').id]);
  const launch = await createMilestone(alex, website.id, { name: 'Public launch', dueDate: day(21)! });
  await linkMilestoneTasks(alex, launch.id, [task(websiteTasks, 'Go-live checklist').id]);

  const mockup = task(websiteTasks, 'Home page mock-up');
  const first = await createComment(
    jordan,
    mockup.id,
    'The hero feels a bit heavy on small screens. Could we try the lighter variant before the review?',
  );
  await createComment(sam, mockup.id, 'Uploaded the lighter hero. The quotes section uses the new type scale.', first.id);
  await uploadAttachment(sam, `/tasks/${mockup.id}/attachments`, {
    name: 'home-hero-light.png',
    mimeType: 'image/png',
    buffer: heroPng(),
  });
  await createComment(jordan, task(websiteTasks, 'Pricing page mock-up').id, 'Please keep the annual toggle on the left.');

  // Mobile App v2.
  const mobile = await createProject(alex, {
    workspaceId: team.id,
    name: MOBILE,
    description: 'Offline mode and a faster onboarding for the iOS and Android apps.',
  });
  await addProjectMember(alex, mobile.id, users.jordan.id, 'MANAGER');
  await addProjectMember(alex, mobile.id, users.sam.id, 'MEMBER');
  const mobileTasks = await plant(mobile, MOBILE_PLAN);
  await addDependency(jordan, task(mobileTasks, 'Conflict resolution UI').id, task(mobileTasks, 'Sync engine spike').id);
  const release = await createMilestone(alex, mobile.id, { name: 'v2.0 release', dueDate: day(25)! });
  await linkMilestoneTasks(alex, release.id, [task(mobileTasks, 'App store listing').id]);
  await createComment(sam, task(mobileTasks, 'Sign-up screens').id, 'The e-mail step now validates as you type.');

  // Alex's personal Todo.
  const [personalTodo] = await workspaceProjects(alex, users.alex.personalWorkspaceId);
  await plant(personalTodo!, PERSONAL_PLAN);

  // The team wiki.
  const handbook = await createWikiPage(alex, team.id, { title: 'Team handbook' });
  await replaceWikiPageContent(
    alex,
    handbook.id,
    doc(
      heading(1, 'Team handbook'),
      paragraph('How Northwind Studio plans, builds and ships. Start with Onboarding if you are new.'),
      heading(2, 'Working agreements'),
      bullets(['Plan in two-week sprints', 'Every task has an owner and a due date', 'Reviews within one working day']),
      heading(2, 'Who to ask'),
      table([
        ['Topic', 'Owner', 'Channel'],
        ['Design system', 'Sam Park', '#design'],
        ['Releases', 'Jordan Lee', '#release'],
        ['Planning', 'Alex Kim', '#planning'],
      ]),
    ),
  );
  const onboarding = await createWikiPage(alex, team.id, { title: 'Onboarding', parentId: handbook.id });
  await replaceWikiPageContent(
    alex,
    onboarding.id,
    doc(
      heading(1, 'Onboarding'),
      paragraph('Your first week: get access, pick a starter task and pair with a teammate.'),
      bullets(['Join the team workspace', 'Read the release process', 'Pick a task labelled "good first task"']),
    ),
  );
  const releaseProcess = await createWikiPage(alex, team.id, { title: 'Release process' });
  await replaceWikiPageContent(
    alex,
    releaseProcess.id,
    doc(
      heading(1, 'Release process'),
      paragraph('We release from main after the checklist below is green.'),
      code('bash', 'npm ci\nnpm run build\nnpm run test\n./scripts/release.sh --tag v2.0.0'),
    ),
  );
  await createWikiPage(alex, team.id, { title: 'Release checklist', parentId: releaseProcess.id });
  await createWikiPage(alex, team.id, { title: 'Meeting notes' });
}

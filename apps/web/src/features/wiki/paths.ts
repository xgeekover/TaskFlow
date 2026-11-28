/** Addresses of the wiki screens; the workspace is part of the path, as for projects (FR-011, A-14). */
export function wikiPath(workspaceId: string): string {
  return `/workspaces/${workspaceId}/wiki`;
}

export function wikiPagePath(workspaceId: string, pageId: string): string {
  return `${wikiPath(workspaceId)}/pages/${pageId}`;
}

export function wikiTrashPath(workspaceId: string): string {
  return `${wikiPath(workspaceId)}/trash`;
}

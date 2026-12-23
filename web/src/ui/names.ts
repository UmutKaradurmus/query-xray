import type { PlanNode } from '../model.ts';

/** PostgreSQL's own node names, which are what people search the documentation for. */
export function nodeTitle(node: PlanNode): string {
  const join = node.details.joinType;
  if (join && join !== 'Inner') return node.type.replace('Join', `${join} Join`).replace('Nested Loop', `Nested Loop ${join}`);
  return node.type;
}

/** What the node works on: a table, an index or the name of the sub-plan. */
export function nodeTarget(node: PlanNode): string {
  if (node.subplan) return node.subplan;
  if (node.relation) return node.alias && node.alias !== node.relation ? `${node.relation} ${node.alias}` : node.relation;
  if (node.index) return node.index;
  if (node.details.sortKey) return node.details.sortKey.replace(/\b[a-z_]+\./g, '');
  if (node.details.groupKey) return node.details.groupKey.replace(/\b[a-z_]+\./g, '');
  return node.details.workers ? `× ${node.details.workers}` : '';
}

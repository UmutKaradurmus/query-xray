// Places a plan as a left-to-right flow: the leaves (where rows come from) on the left, the result on the right.
import type { PlanNode } from './model.ts';

export interface Placed {
  key: string;
  node: PlanNode;
  x: number;
  y: number;
  width: number;
  height: number;
  /** Part of this plan's time, printed on the node. */
  share: number;
  /** Part of the reference time, which colours and sizes the node so that two plans compare. */
  weight: number;
}

export interface Edge {
  key: string;
  from: Placed;
  to: Placed;
  /** A CTE, InitPlan or SubPlan: not part of the row stream of its parent. */
  side: boolean;
}

export interface Layout {
  nodes: Placed[];
  edges: Edge[];
  width: number;
  height: number;
}

export const NODE_WIDTH = 128;
const COLUMN_GAP = 38;
const ROW_GAP = 14;
const MIN_HEIGHT = 62;
const EXTRA_HEIGHT = 44;

export function flatten(node: PlanNode): PlanNode[] {
  return [node, ...node.children.flatMap(flatten)];
}

export function totalMs(root: PlanNode): number {
  return Math.max(root.totalMs, 0.000001);
}

/**
 * Keys that survive a change of plan, so the same piece of the query can be animated from the old plan to the
 * new one: scans are known by the table alias they read, other nodes by their type and order of appearance.
 */
export function keys(root: PlanNode): Map<number, string> {
  const seen = new Map<string, number>();
  const result = new Map<number, string>();
  for (const node of flatten(root)) {
    const base = node.alias ? `scan:${node.alias}` : node.type;
    const count = seen.get(base) ?? 0;
    seen.set(base, count + 1);
    result.set(node.id, `${base}#${count}`);
  }
  return result;
}

export function layout(root: PlanNode, reference = totalMs(root)): Layout {
  const names = keys(root);
  const total = totalMs(root);
  const depth = (n: PlanNode): number => 1 + Math.max(0, ...n.children.map(depth));
  const columns = depth(root);
  const nodes: Placed[] = [];
  const edges: Edge[] = [];
  let nextY = 0;

  const place = (node: PlanNode, level: number): Placed => {
    const children = node.children.map((c) => place(c, level + 1));
    const share = Math.min(1, node.selfMs / total);
    const weight = Math.min(1, node.selfMs / reference);
    const height = MIN_HEIGHT + Math.round(EXTRA_HEIGHT * weight);
    let y: number;
    if (children.length === 0) {
      y = nextY;
      nextY += height + ROW_GAP;
    } else {
      const centres = children.map((c) => c.y + c.height / 2);
      y = (Math.min(...centres) + Math.max(...centres)) / 2 - height / 2;
      // A tall parent of a short child must not rise into the branch above it.
      const top = Math.min(...children.map((c) => c.y));
      if (y < top) {
        y = top;
        nextY = Math.max(nextY, y + height + ROW_GAP);
      }
    }
    const placed: Placed = { key: names.get(node.id)!, node, x: (columns - 1 - level) * (NODE_WIDTH + COLUMN_GAP), y, width: NODE_WIDTH, height, share, weight };
    nodes.push(placed);
    children.forEach((child, i) => {
      edges.push({ key: `${child.key}>${placed.key}`, from: child, to: placed, side: node.children[i]!.subplan !== null });
    });
    return placed;
  };
  place(root, 0);

  return {
    nodes,
    edges,
    width: columns * NODE_WIDTH + (columns - 1) * COLUMN_GAP,
    height: Math.max(...nodes.map((n) => n.y + n.height)),
  };
}

/** Line thickness for a number of rows, on a logarithmic scale so that 14 and 1.2 million both read. */
export function edgeWidth(rows: number): number {
  return Math.min(20, 1.5 + 2.6 * Math.log10(Math.max(rows, 0) + 1));
}

/** Five steps from paper to brick. Never the only signal: every node also prints its share. */
export function heat(share: number): 0 | 1 | 2 | 3 | 4 {
  return share < 0.02 ? 0 : share < 0.15 ? 1 : share < 0.35 ? 2 : share < 0.6 ? 3 : 4;
}

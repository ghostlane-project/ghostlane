// Tabs for the systems, written so that GitHub shows them as plain headings:
//
//   <!-- tabs -->
//   #### Android
//   ...
//   #### iPhone
//   ...
//   <!-- /tabs -->
//
// The headings between the marks name the tabs. The choice is remembered and is
// the same in every block of the site.
const OPEN = /^<!--\s*tabs\s*-->$/;
const CLOSE = /^<!--\s*\/tabs\s*-->$/;

const mark = (node, pattern) => node.type === 'html' && pattern.test(node.value.trim());
const words = (node) => node.value ?? (node.children ?? []).map(words).join('');
const attribute = (name, value) => ({ type: 'mdxJsxAttribute', name, value });
const element = (name, attributes, children) => ({ type: 'mdxJsxFlowElement', name, attributes, children });
// The tab's name again inside it, shown only where there are no scripts.
const tabName = (label) => element('p', [attribute('className', 'gl-tabname')], [{ type: 'text', value: label }]);

function group(nodes, file) {
  const first = nodes[0];
  if (first?.type !== 'heading') throw new Error(`${file}: a heading must follow <!-- tabs -->`);
  const items = [];
  for (const node of nodes) {
    if (node.type === 'heading' && node.depth === first.depth) {
      const label = words(node).trim();
      items.push({ label, children: [] });
    } else {
      items.at(-1).children.push(node);
    }
  }
  return element('Tabs', [attribute('groupId', 'system'), attribute('className', 'gl-tabs')],
    items.map(({ label, children }) =>
      element('TabItem', [attribute('value', label.toLowerCase()), attribute('label', label)],
        [tabName(label), ...children])));
}

function walk(parent, file) {
  if (!parent.children) return;
  const out = [];
  let open = null;
  for (const node of parent.children) {
    if (mark(node, OPEN)) {
      if (open) throw new Error(`${file}: <!-- tabs --> inside tabs`);
      open = [];
    } else if (mark(node, CLOSE)) {
      if (!open) throw new Error(`${file}: <!-- /tabs --> without <!-- tabs -->`);
      out.push(group(open, file));
      open = null;
    } else {
      walk(node, file);
      (open ?? out).push(node);
    }
  }
  if (open) throw new Error(`${file}: <!-- tabs --> is not closed`);
  parent.children = out;
}

export default function tabs() {
  return (tree, file) => walk(tree, file?.path ?? 'document');
}

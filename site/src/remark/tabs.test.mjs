import assert from 'node:assert/strict';
import test from 'node:test';
import tabs from './tabs.mjs';

const html = (value) => ({ type: 'html', value });
const heading = (depth, value) => ({ type: 'heading', depth, children: [{ type: 'text', value }] });
const paragraph = (value) => ({ type: 'paragraph', children: [{ type: 'text', value }] });

test('headings between the marks become tabs', () => {
  const tree = { type: 'root', children: [
    html('<!-- tabs -->'), heading(4, 'Android'), paragraph('a'), heading(4, 'iPhone'), paragraph('b'),
    html('<!-- /tabs -->'), paragraph('after'),
  ] };
  tabs()(tree);
  assert.equal(tree.children.length, 2);
  const [block] = tree.children;
  assert.equal(block.name, 'Tabs');
  assert.deepEqual(block.children.map((c) => c.attributes[1].value), ['Android', 'iPhone']);
  assert.equal(block.children[1].children[1].children[0].value, 'b');
});

test('a block that is not closed is an error', () => {
  assert.throws(() => tabs()({ type: 'root', children: [html('<!-- tabs -->'), heading(4, 'Mac')] }), /not closed/);
});

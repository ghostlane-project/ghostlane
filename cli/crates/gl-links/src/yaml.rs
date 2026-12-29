//! One entry of a YAML mapping as JSON, for the readers that take JSON: the
//! twin of the app's `YamlTree`.
//!
//! Every scalar keeps the text it was written with: a Reality short id of
//! `60e12` or `0123` is an id, not a number. Anchors, aliases and merge keys
//! (`<<`) are followed. The file is somebody else's, so what one entry may
//! grow to through its aliases and merges is bounded, and so is its depth.

use std::collections::HashMap;

use serde_json::{Map, Value};
use yaml_rust2::parser::{Event, Parser};
use yaml_rust2::scanner::TScalarStyle;

const MAX_NODES: usize = 300_000;
const MAX_DEPTH: usize = 16;
const MAX_CHARS: usize = 16 * 1024 * 1024;

/// The entry `key` of the mapping `text` is, or none: no YAML, no such entry,
/// or too much of it.
pub fn entry(text: &str, key: &str) -> Option<Value> {
    // Every list of links comes by here: what cannot hold the entry is not parsed.
    let quotes = ['"', '\''];
    let named = text.lines().any(|line| {
        line.trim_start_matches(quotes)
            .strip_prefix(key)
            .is_some_and(|rest| {
                rest.trim_start_matches(['"', '\'', ' ', '\t'])
                    .starts_with(':')
            })
    });
    if !named || text.len() > MAX_CHARS {
        return None;
    }
    let tree = Tree::read(text)?;
    let Node::Mapping(entries) = tree.nodes.get(tree.root?)? else {
        return None;
    };
    let (_, value) = entries
        .iter()
        .rev()
        .find(|(name, _)| matches!(&tree.nodes[*name], Node::Scalar { text, .. } if text == key))?;
    Reader {
        nodes: &tree.nodes,
        left: MAX_NODES,
        chars: MAX_CHARS,
    }
    .json(*value, 0)
}

/// A node, its children by their place in `Tree::nodes`: an alias is the node
/// it names, not a copy, and a deep tree is dropped without recursion.
enum Node {
    Scalar { text: String, plain: bool },
    Sequence(Vec<usize>),
    Mapping(Vec<(usize, usize)>),
}

struct Open {
    node: usize,
    key: Option<usize>,
}

#[derive(Default)]
struct Tree {
    nodes: Vec<Node>,
    root: Option<usize>,
}

impl Tree {
    /// The first document of `text`, from the parser's events.
    fn read(text: &str) -> Option<Tree> {
        let mut tree = Tree::default();
        let mut anchors: HashMap<usize, usize> = HashMap::new();
        let mut open: Vec<Open> = Vec::new();
        let mut parser = Parser::new_from_str(text);
        loop {
            let (node, anchor, opens) = match parser.next_token().ok()?.0 {
                Event::Alias(id) => {
                    let at = *anchors.get(&id)?;
                    tree.put(&mut open, at);
                    continue;
                }
                Event::Scalar(text, style, anchor, _) => {
                    let plain = style == TScalarStyle::Plain;
                    (Node::Scalar { text, plain }, anchor, false)
                }
                Event::SequenceStart(anchor, _) => (Node::Sequence(Vec::new()), anchor, true),
                Event::MappingStart(anchor, _) => (Node::Mapping(Vec::new()), anchor, true),
                Event::SequenceEnd | Event::MappingEnd => {
                    open.pop();
                    continue;
                }
                Event::DocumentEnd | Event::StreamEnd => return Some(tree),
                Event::Nothing | Event::StreamStart | Event::DocumentStart => continue,
            };
            let at = tree.nodes.len();
            tree.nodes.push(node);
            if anchor != 0 {
                anchors.insert(anchor, at);
            }
            tree.put(&mut open, at);
            if opens {
                open.push(Open {
                    node: at,
                    key: None,
                });
            }
        }
    }

    fn put(&mut self, open: &mut [Open], at: usize) {
        let Some(parent) = open.last_mut() else {
            self.root = Some(at);
            return;
        };
        match &mut self.nodes[parent.node] {
            Node::Sequence(items) => items.push(at),
            Node::Mapping(entries) => match parent.key.take() {
                Some(key) => entries.push((key, at)),
                None => parent.key = Some(at),
            },
            Node::Scalar { .. } => {}
        }
    }
}

struct Reader<'a> {
    nodes: &'a [Node],
    left: usize,
    /// The text of the scalars, counted each time an alias brings one again.
    chars: usize,
}

impl<'a> Reader<'a> {
    fn take(&mut self, depth: usize) -> Option<()> {
        self.left = self.left.checked_sub(1)?;
        (depth <= MAX_DEPTH).then_some(())
    }

    fn json(&mut self, at: usize, depth: usize) -> Option<Value> {
        self.take(depth)?;
        let nodes = self.nodes;
        Some(match &nodes[at] {
            Node::Scalar { text, plain } => {
                self.chars = self.chars.checked_sub(text.len())?;
                if *plain && matches!(text.as_str(), "" | "~" | "null" | "Null" | "NULL") {
                    Value::Null
                } else {
                    Value::String(text.clone())
                }
            }
            Node::Sequence(items) => Value::Array(
                items
                    .iter()
                    .map(|item| self.json(*item, depth + 1))
                    .collect::<Option<_>>()?,
            ),
            Node::Mapping(_) => {
                let mut object = Map::new();
                for (key, value) in self.entries(at, depth)? {
                    object.insert(key.to_string(), self.json(value, depth + 1)?);
                }
                Value::Object(object)
            }
        })
    }

    /// A mapping's own entries, then those it merges in: what is written nearer wins.
    fn entries(&mut self, at: usize, depth: usize) -> Option<HashMap<&'a str, usize>> {
        let nodes = self.nodes;
        let mut all = HashMap::new();
        let mut merged: Vec<usize> = Vec::new();
        let Node::Mapping(own) = &nodes[at] else {
            return Some(all);
        };
        for (key, value) in own {
            self.take(depth)?;
            let Node::Scalar { text, plain } = &nodes[*key] else {
                continue;
            };
            if *plain && text == "<<" {
                // Each mapping merged in is work, whether it brings a key or not.
                let items = match &nodes[*value] {
                    Node::Sequence(items) => items.as_slice(),
                    _ => std::slice::from_ref(value),
                };
                for item in items {
                    self.take(depth)?;
                    merged.push(*item);
                }
            } else {
                all.insert(text.as_str(), *value);
            }
        }
        for from in merged {
            for (key, value) in self.entries(from, depth + 1)? {
                all.entry(key).or_insert(value);
            }
        }
        Some(all)
    }
}

#[cfg(test)]
mod tests {
    use super::entry;
    use serde_json::json;

    #[test]
    fn a_scalar_keeps_its_text_and_an_empty_one_is_null() {
        let text = "list:\n- {a: 0123, b: 60e12, c: '', d: ~, e: \"null\", f: True}\n";
        assert_eq!(
            entry(text, "list"),
            Some(
                json!([{"a": "0123", "b": "60e12", "c": "", "d": null, "e": "null", "f": "True"}])
            )
        );
    }

    #[test]
    fn a_merge_never_overrides_what_is_written_nearer() {
        let text = "base: &b {a: 1, b: 1}\nmore: &m {b: 2, c: 2}\nlist:\n- <<: [*b, *m]\n  a: 3\n";
        assert_eq!(
            entry(text, "list"),
            Some(json!([{"a": "3", "b": "1", "c": "2"}]))
        );
    }

    /// Ten aliases of ten aliases, eight times over, and a node inside itself.
    #[test]
    fn a_file_that_grows_through_its_aliases_is_refused() {
        let mut text = "a0: &a0 [x, x, x, x, x, x, x, x, x, x]\n".to_string();
        for i in 1..9 {
            let aliases = vec![format!("*a{}", i - 1); 10].join(", ");
            text += &format!("a{i}: &a{i} [{aliases}]\n");
        }
        assert_eq!(entry(&format!("{text}list: *a8\n"), "list"), None);
        assert_eq!(entry("list: &l [*l]\n", "list"), None);
        assert_eq!(entry("list: &l {<<: *l}\n", "list"), None);
    }

    /// Merges of mappings that bring no key, repeated by aliases: a few
    /// megabytes that would take hours if only keys were counted.
    #[test]
    fn a_merge_of_nothing_is_work_all_the_same() {
        let list = |name: &str, count: usize| vec![name; count].join(",");
        let text = format!(
            "e: &e {{}}\nm: &m {{<<: [{}]}}\nlist: [{}]\n",
            list("*e", 200_000),
            list("*m", 100_000)
        );
        let started = std::time::Instant::now();
        assert_eq!(entry(&text, "list"), None);
        assert!(started.elapsed() < std::time::Duration::from_secs(30));
    }

    #[test]
    fn deep_nesting_is_refused_and_not_a_crash() {
        let deep = "[".repeat(200) + &"]".repeat(200);
        assert_eq!(entry(&format!("list: {deep}\n"), "list"), None);
        let blocks: String = (0..20_000)
            .map(|i| format!("{}- \n", " ".repeat(i % 200)))
            .collect();
        let _ = entry(&format!("list:\n{blocks}"), "list");
    }
}

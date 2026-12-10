//! Sub-millisecond in-memory full-text inverted index combining Unicode case-folded
//! word tokens and 3-gram substring postings for instant clipboard, timeline, and
//! notification search.

use std::collections::{HashMap, HashSet};

/// Inverted index supporting exact-token, prefix, and arbitrary substring multi-term queries.
#[derive(Default)]
pub struct FtsIndex {
    doc_text: HashMap<String, String>,
    doc_tokens: HashMap<String, HashSet<String>>,
    doc_trigrams: HashMap<String, HashSet<[char; 3]>>,
    token_postings: HashMap<String, HashSet<String>>,
    trigram_postings: HashMap<[char; 3], HashSet<String>>,
}

impl FtsIndex {
    pub fn new() -> Self {
        Self::default()
    }

    pub fn clear(&mut self) {
        self.doc_text.clear();
        self.doc_tokens.clear();
        self.doc_trigrams.clear();
        self.token_postings.clear();
        self.trigram_postings.clear();
    }

    /// Inserts or replaces a document in the inverted index.
    pub fn upsert(&mut self, doc_id: &str, fields: &[&str]) {
        self.remove(doc_id);

        let mut normalized = String::new();
        for field in fields {
            if !field.trim().is_empty() {
                if !normalized.is_empty() {
                    normalized.push(' ');
                }
                normalized.push_str(&field.to_lowercase());
            }
        }
        if normalized.is_empty() {
            return;
        }

        let tokens = extract_tokens(&normalized);
        let trigrams = extract_trigrams(&normalized);
        let id_owned = doc_id.to_string();

        for tok in &tokens {
            self.token_postings
                .entry(tok.clone())
                .or_default()
                .insert(id_owned.clone());
        }
        for tri in &trigrams {
            self.trigram_postings
                .entry(*tri)
                .or_default()
                .insert(id_owned.clone());
        }

        self.doc_text.insert(id_owned.clone(), normalized);
        self.doc_tokens.insert(id_owned.clone(), tokens);
        self.doc_trigrams.insert(id_owned, trigrams);
    }

    /// Removes a document and cleans up empty posting sets.
    pub fn remove(&mut self, doc_id: &str) {
        self.doc_text.remove(doc_id);
        if let Some(tokens) = self.doc_tokens.remove(doc_id) {
            for tok in tokens {
                if let Some(set) = self.token_postings.get_mut(&tok) {
                    set.remove(doc_id);
                    if set.is_empty() {
                        self.token_postings.remove(&tok);
                    }
                }
            }
        }
        if let Some(trigrams) = self.doc_trigrams.remove(doc_id) {
            for tri in trigrams {
                if let Some(set) = self.trigram_postings.get_mut(&tri) {
                    set.remove(doc_id);
                    if set.is_empty() {
                        self.trigram_postings.remove(&tri);
                    }
                }
            }
        }
    }

    /// Returns matching document IDs (optionally restricted by an `id_prefix` namespace)
    /// ranked by exact-token hit count descending.
    pub fn search(&self, query: &str, id_prefix: Option<&str>) -> Vec<String> {
        let terms: Vec<String> = query
            .to_lowercase()
            .split_whitespace()
            .map(str::trim)
            .filter(|t| !t.is_empty())
            .map(ToOwned::to_owned)
            .collect();
        if terms.is_empty() {
            return Vec::new();
        }

        let mut candidates: Option<HashSet<String>> = None;

        for term in &terms {
            let term_matches = self.candidates_for_term(term, id_prefix);
            candidates = Some(match candidates {
                None => term_matches,
                Some(prev) => prev.intersection(&term_matches).cloned().collect(),
            });
            if candidates.as_ref().is_some_and(HashSet::is_empty) {
                return Vec::new();
            }
        }

        let mut scored: Vec<(usize, String)> = candidates
            .unwrap_or_default()
            .into_iter()
            .filter(|id| {
                self.doc_text
                    .get(id)
                    .is_some_and(|text| terms.iter().all(|t| text.contains(t.as_str())))
            })
            .map(|id| {
                let exact_hits = self
                    .doc_tokens
                    .get(&id)
                    .map(|set| terms.iter().filter(|t| set.contains(*t)).count())
                    .unwrap_or(0);
                (exact_hits, id)
            })
            .collect();

        scored.sort_by(|a, b| b.0.cmp(&a.0).then_with(|| a.1.cmp(&b.1)));
        scored.into_iter().map(|(_, id)| id).collect()
    }

    fn candidates_for_term(&self, term: &str, id_prefix: Option<&str>) -> HashSet<String> {
        let chars: Vec<char> = term.chars().collect();
        let filter_prefix = |id: &String| id_prefix.is_none_or(|p| id.starts_with(p));

        if chars.len() >= 3 {
            // Intersect trigram posting lists for fast O(smallest posting) candidate filtering.
            let mut tris: Vec<[char; 3]> = chars.windows(3).map(|w| [w[0], w[1], w[2]]).collect();
            tris.sort_unstable();
            tris.dedup();

            let mut posting_lists: Vec<&HashSet<String>> = Vec::with_capacity(tris.len());
            for tri in tris {
                match self.trigram_postings.get(&tri) {
                    Some(set) => posting_lists.push(set),
                    None => return HashSet::new(),
                }
            }
            posting_lists.sort_by_key(|s| s.len());
            let mut iter = posting_lists.into_iter();
            let Some(first) = iter.next() else {
                return HashSet::new();
            };
            let mut acc: HashSet<String> = first
                .iter()
                .filter(|id| filter_prefix(id))
                .cloned()
                .collect();
            for next in iter {
                acc.retain(|id| next.contains(id));
                if acc.is_empty() {
                    break;
                }
            }
            acc
        } else {
            // Short 1-2 char queries scan doc_text directly (always exact).
            self.doc_text
                .iter()
                .filter(|(id, text)| filter_prefix(id) && text.contains(term))
                .map(|(id, _)| id.clone())
                .collect()
        }
    }
}

fn extract_tokens(normalized: &str) -> HashSet<String> {
    normalized
        .split(|c: char| !c.is_alphanumeric())
        .filter(|tok| !tok.is_empty())
        .map(ToOwned::to_owned)
        .collect()
}

fn extract_trigrams(normalized: &str) -> HashSet<[char; 3]> {
    let chars: Vec<char> = normalized.chars().collect();
    let mut set = HashSet::new();
    for w in chars.windows(3) {
        set.insert([w[0], w[1], w[2]]);
    }
    set
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn supports_multi_term_substring_and_updates() {
        let mut fts = FtsIndex::new();
        fts.upsert("clip:1", &["https://youtube.com/watch?v=abc", "Chrome"]);
        fts.upsert("clip:2", &["Invoice 2026 Q4 final.pdf", "Explorer"]);
        fts.upsert("tl:1", &["Invoice 2026 receipt", "Pixel 9"]);

        // Substring query via trigrams ("tube" matches "youtube.com").
        assert_eq!(fts.search("tube", Some("clip:")), vec!["clip:1"]);

        // Multi-term AND query across namespaces vs filtered namespace.
        let all = fts.search("invoice 2026", None);
        assert_eq!(all.len(), 2);
        assert_eq!(fts.search("invoice 2026", Some("tl:")), vec!["tl:1"]);

        // Short 2-char query.
        assert_eq!(fts.search("q4", Some("clip:")), vec!["clip:2"]);

        // Removal cleans up postings cleanly.
        fts.remove("clip:1");
        assert!(fts.search("tube", Some("clip:")).is_empty());
    }
}

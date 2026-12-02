-- Full-text indexes. Kept out of the app's .sq files because they are created here
-- and only read by the app through raw queries (see DictionaryRepository).
CREATE VIRTUAL TABLE gloss_fts USING fts4(text, ent_seq, sense_idx, notindexed=ent_seq, notindexed=sense_idx, tokenize=porter);
CREATE VIRTUAL TABLE gloss_fts_id USING fts4(text, ent_seq, sense_idx, notindexed=ent_seq, notindexed=sense_idx);
CREATE VIRTUAL TABLE kanji_meaning_fts USING fts4(text, literal, notindexed=literal, tokenize=porter);
CREATE VIRTUAL TABLE kanji_meaning_fts_id USING fts4(text, literal, notindexed=literal);

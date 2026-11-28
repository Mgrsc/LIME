#include <algorithm>
#include <filesystem>
#include <iostream>
#include <tuple>
#include <rime_api.h>
#include <rime/context.h>
#include <rime/config.h>
#include <rime/algo/syllabifier.h>
#include <rime/candidate.h>
#include <rime/commit_history.h>
#include <rime/dict/dictionary.h>
#include <rime/dict/level_db.h>
#include <rime/dict/user_dictionary.h>
#include <rime/engine.h>
#include <rime/gear/grammar.h>
#include <rime/gear/lime_learning_selection.h>
#include <rime/gear/lime_user_dict_writes.h>
#include <rime/gear/script_translator.h>
#include <rime/gear/sentence_search.h>
#include <rime/gear/translator_commons.h>
#include <rime/registry.h>
#include <rime/schema.h>
#include <rime/ticket.h>
#include <rime/menu.h>

using namespace rime;

class BudgetTranslator : public ScriptTranslator {
 public:
  explicit BudgetTranslator(Engine* engine)
      : ScriptTranslator(Ticket(engine, "translator", "script_translator")) {}

  an<SentenceSearchBudget> budget() const { return search_budget_; }
  Dictionary* dictionary() const { return dict_.get(); }
};

void Require(bool condition, const char* message) {
  if (!condition)
    throw std::runtime_error(message);
}

class ReadErrorDb : public LevelDb {
 public:
  using LevelDb::LevelDb;
  DbReadStatus Read(const string&, string*) override {
    return DbReadStatus::Error;
  }
};

void TestAddEntryIfAbsent(const string& directory) {
  auto* component = UserDb::Require("userdb");
  an<Db> db(component->Create("personal_entry_test"));
  UserDictionary dictionary("personal_entry_test", db);
  Require(dictionary.Load(), "Personal entry database did not load");
  DictEntry entry;
  entry.text = "personal";
  entry.custom_code = "test ";
  entry.has_abbreviated_selection = true;
  const string key = "test \tpersonal";
  string value;
  Require(dictionary.NewTransaction() && dictionary.AddEntryIfAbsent(entry) &&
              dictionary.AddEntryIfAbsent(entry),
          "First construction or repeated pending construction failed");
  Require(db->Read(key, &value) == DbReadStatus::Found &&
              UserDbValue(value).commits == 1 &&
              !UserDbValue(value).has_abbreviated_selection,
          "First construction did not remain a single unscoped entry");
  Require(dictionary.RevertRecentTransaction() &&
              db->Read(key, &value) == DbReadStatus::Missing,
          "Undo retained first construction");
  Require(dictionary.AddEntryIfAbsent(entry) && db->Fetch(key, &value),
          "First construction was not stored");
  const string before = value;
  const auto tick = dictionary.tick();
  Require(dictionary.AddEntryIfAbsent(entry) && db->Fetch(key, &value) &&
              value == before && dictionary.tick() == tick,
          "Repeated construction modified existing metadata");
  for (const string existing : {"c=-3 d=2 t=7", "invalid", "c=0 d=0 t=0"}) {
    Require(db->Update(key, existing) && dictionary.AddEntryIfAbsent(entry) &&
                db->Fetch(key, &value) && value == existing,
            "Construction replaced a retained or malformed record");
  }
  entry.text = "private";
  lime::set_user_dict_writes_enabled(false);
  Require(!dictionary.AddEntryIfAbsent(entry), "Private construction was written");
  lime::set_user_dict_writes_enabled(true);
  db->disable();
  Require(!dictionary.AddEntryIfAbsent(entry), "Disabled database accepted construction");
  db->enable();
  an<Db> failure = New<ReadErrorDb>(path(directory) / "read_error", "read_error");
  UserDictionary unreadable("read_error", failure);
  Require(unreadable.Load() && !unreadable.AddEntryIfAbsent(entry) &&
              !failure->Fetch("test \tprivate", &value),
          "Read failure was interpreted as a missing entry");
}

void TestPersonalPhraseExposure(bool weight_ordered, bool contextual) {
  the<Engine> engine(Engine::Create());
  auto* schema = new Schema("pinyin");
  schema->config()->SetBool("translator/weight_ordered", weight_ordered);
  schema->config()->SetBool("translator/contextual_suggestions", contextual);
  schema->config()->SetString("translator/user_dict",
      "personal_exposure_" + std::to_string(weight_ordered) + "_" +
          std::to_string(contextual));
  engine->ApplySchema(schema);
  auto* context = engine->context();
  BudgetTranslator translator(engine.get());
  auto* dictionary = translator.dictionary();
  Syllabary syllabary;
  Require(dictionary->primary_table()->GetSyllabary(&syllabary),
          "Personal fixture has no syllabary");
  map<string, SyllableId> ids;
  SyllableId id = 0;
  for (const auto& syllable : syllabary)
    ids.emplace(syllable, id++);
  auto entry = [&](const string& text, const vector<string>& syllables) {
    DictEntry result;
    result.text = text;
    for (const auto& syllable : syllables)
      result.code.push_back(ids.at(syllable));
    return result;
  };
  auto personal = entry(u8"\u674e\u5c0f\u67d4", {"li", "xiao", "rou"});
  auto system = entry(u8"\u4e2d\u56fd", {"zhong", "guo"});
  auto other_reading = entry(system.text, {"zhong", "gua"});
  Require(dictionary->CheckEntry(personal.text, personal.code) == EntryPresence::Absent &&
              dictionary->CheckEntry(system.text, system.code) == EntryPresence::Present &&
              dictionary->CheckEntry(other_reading.text, other_reading.code) == EntryPresence::Absent,
          "System entry presence ignored text or complete pronunciation");
  size_t allowance = 0;
  Require(dictionary->CheckEntry(system.text, system.code, &allowance) == EntryPresence::Unknown,
          "Presence scan exhaustion was treated as absence");
  Dictionary unloaded("unloaded", {}, {}, nullptr);
  Require(unloaded.CheckEntry(personal.text, personal.code) == EntryPresence::Unknown,
          "Unavailable dictionary was treated as absence");
  auto tables = dictionary->tables();
  tables.push_back(New<Table>(path("unavailable-personal-pack.table.bin")));
  Dictionary partial("partial", {}, tables, dictionary->prism());
  Require(partial.CheckEntry(personal.text, personal.code) == EntryPresence::Unknown &&
              partial.CheckEntry(system.text, system.code) == EntryPresence::Present,
          "Unavailable pack was treated as absence or hid a confirmed system entry");
  auto query = [&](const string& input) {
    context->Clear();
    context->set_input(input);
    Segment segment(0, input.size());
    segment.tags.insert("abc");
    return translator.Query(input, segment);
  };
  auto baseline = query("lxr");
  Require(baseline && baseline->Peek(), "Personal fixture has no baseline");
  const auto head = baseline->Peek()->text();
  Require(translator.user_dict()->UpdateEntry(personal, 1), "Cannot seed personal fixture");
  auto translation = query("lxr");
  Require(translation && translation->Peek()->text() == head,
          "Personal exposure replaced the baseline head");
  Require(translation->Next() && translation->Peek()->text() == personal.text,
          "Personal phrase was not exposed immediately after the head");
  auto promoted = As<Phrase>(translation->Peek());
  Require(promoted && promoted->entry().is_abbreviated &&
              !promoted->entry().has_abbreviated_selection &&
              promoted->start() == 0 && promoted->end() == 3 &&
              promoted->spans().Count() == 3 && !promoted->preedit().empty(),
          "Exposed phrase lost spelling or input metadata");
  size_t occurrences = 1;
  for (size_t index = 0; translation->Next() && index < 512; ++index)
    occurrences += translation->Peek()->text() == personal.text;
  Require(occurrences == 1, "Exposed phrase remained duplicated in the tail");
  auto competitor = entry(u8"\u674e\u5c0f\u7136", {"li", "xiao", "ran"});
  Require(translator.user_dict()->UpdateEntry(competitor, 5), "Cannot seed competing personal phrase");
  translation = query("lxr");
  Require(translation->Peek()->text() == head && translation->Next() &&
              translation->Peek()->text() == competitor.text,
          "Personal competition ignored effective native weight");
  personal.has_abbreviated_selection = true;
  Require(translator.user_dict()->UpdateEntry(personal, 1), "Cannot seed explicit abbreviation preference");
  translation = query("lxr");
  Require(translation->Peek()->text() == personal.text,
          "Weak exposure replaced an explicit abbreviation preference");
}

void TestSystemWordAbbreviatedExposure(bool weight_ordered, bool contextual) {
  the<Engine> engine(Engine::Create());
  auto* schema = new Schema("pinyin");
  schema->config()->SetBool("translator/weight_ordered", weight_ordered);
  schema->config()->SetBool("translator/contextual_suggestions", contextual);
  schema->config()->SetString("translator/user_dict",
      "system_exposure_" + std::to_string(weight_ordered) + "_" +
          std::to_string(contextual));
  engine->ApplySchema(schema);
  auto* context = engine->context();
  for (const string option : {"ascii_mode", "emoji", "traditionalization"})
    context->set_option(option, false);
  BudgetTranslator translator(engine.get());
  Syllabary syllabary;
  Require(translator.dictionary()->primary_table()->GetSyllabary(&syllabary),
          "System exposure fixture has no syllabary");
  map<string, SyllableId> ids;
  SyllableId id = 0;
  for (const auto& syllable : syllabary)
    ids.emplace(syllable, id++);
  auto entry = [&](const string& text, const vector<string>& syllables) {
    DictEntry result;
    result.text = text;
    for (const auto& syllable : syllables)
      result.code.push_back(ids.at(syllable));
    return result;
  };
  auto query = [&](const string& input) {
    context->Clear();
    context->set_input(input);
    Segment segment(0, input.size());
    segment.tags.insert("abc");
    return translator.Query(input, segment);
  };
  auto baseline = query("cc");
  Require(baseline && baseline->Peek(), "System exposure fixture has no baseline");
  const string baseline_head = baseline->Peek()->text();
  Require(baseline->Next() && baseline->Peek(),
          "System exposure fixture has no second candidate");
  const string baseline_second = baseline->Peek()->text();

  auto rare_system = entry(u8"\u5f73\u4e8d", {"chi", "chu"});
  auto top_first = entry(u8"\u7eaf\u7cb9", {"chun", "cui"});
  auto top_second = entry(u8"\u4ece\u6b64", {"cong", "ci"});
  auto single_char = entry(u8"\u63c9", {"rou"});
  auto full_path_word = entry(u8"\u5e73\u5b89", {"ping", "an"});

  Require(translator.user_dict()->UpdateEntry(rare_system, 1),
          "Cannot seed rare system word");
  auto translation = query("cc");
  Require(translation && translation->Peek()->text() == baseline_head,
          "Rare system word exposure replaced the baseline head");
  Require(translation->Next() && translation->Peek()->text() == rare_system.text,
          "Rare system word was not exposed at position 2");
  auto promoted = As<Phrase>(translation->Peek());
  Require(promoted && promoted->entry().is_abbreviated &&
              !promoted->entry().has_abbreviated_selection &&
              promoted->start() == 0 && promoted->end() == 2,
          "Exposed system word lost abbreviation metadata");
  Require(translation->Next() && translation->Peek()->text() == baseline_second,
          "Original second candidate did not shift to position 3");
  size_t occurrences = 1;
  for (size_t index = 0; translation->Next() && index < 512; ++index)
    occurrences += translation->Peek()->text() == rare_system.text;
  Require(occurrences == 1, "Exposed system word remained duplicated in the tail");

  Require(translator.user_dict()->UpdateEntry(top_first, 10) &&
              translator.user_dict()->UpdateEntry(top_second, 8),
          "Cannot seed top-2 competing words");
  translation = query("cc");
  Require(translation && translation->Peek()->text() == top_first.text &&
              translation->Next() &&
              translation->Peek()->text() == rare_system.text &&
              translation->Next() &&
              translation->Peek()->text() == top_second.text,
          "Top-2 words consumed the exposure slot instead of skipping");

  Require(translator.user_dict()->UpdateEntry(single_char, 20),
          "Cannot seed single-char word");
  translation = query("r");
  Require(translation && !translation->exhausted() &&
              translation->Peek()->text() != single_char.text &&
              (!translation->Next() ||
               translation->Peek()->text() != single_char.text),
          "Single-char word polluted single-letter abbreviation");

  Require(translator.user_dict()->UpdateEntry(full_path_word, 20),
          "Cannot seed full-path word");
  translation = query("pan");
  Require(translation && !translation->exhausted() &&
              translation->Peek()->text() != full_path_word.text &&
              (!translation->Next() ||
               translation->Peek()->text() != full_path_word.text),
          "System word polluted full-spelling input");

  rare_system.has_abbreviated_selection = true;
  Require(translator.user_dict()->UpdateEntry(rare_system, 1),
          "Cannot upgrade system word with explicit abbreviation selection");
  translation = query("cc");
  Require(translation && translation->Peek()->text() == rare_system.text,
          "Explicit abbreviation selection did not promote rare system word to head");
}

void TestSameTextMultiReadingExposure(bool weight_ordered) {
  the<Engine> engine(Engine::Create());
  auto* schema = new Schema("pinyin");
  schema->config()->SetBool("translator/weight_ordered", weight_ordered);
  schema->config()->SetString(
      "translator/user_dict",
      "multi_reading_exposure_" + std::to_string(weight_ordered));
  engine->ApplySchema(schema);
  auto* context = engine->context();
  for (const string option : {"ascii_mode", "emoji", "traditionalization"})
    context->set_option(option, false);
  BudgetTranslator translator(engine.get());
  auto* dictionary = translator.dictionary();
  Syllabary syllabary;
  Require(dictionary->primary_table()->GetSyllabary(&syllabary),
          "Multi-reading fixture has no syllabary");
  map<string, SyllableId> ids;
  SyllableId id = 0;
  for (const auto& syllable : syllabary)
    ids.emplace(syllable, id++);
  auto entry = [&](const string& text, const vector<string>& syllables) {
    DictEntry result;
    result.text = text;
    for (const auto& syllable : syllables)
      result.code.push_back(ids.at(syllable));
    return result;
  };
  auto query = [&](const string& input) {
    context->Clear();
    context->set_input(input);
    Segment segment(0, input.size());
    segment.tags.insert("abc");
    return translator.Query(input, segment);
  };
  auto system_reading = entry(u8"\u90fd\u5b89", {"du", "an"});
  auto personal_reading = entry(u8"\u90fd\u5b89", {"dou", "an"});
  Require(dictionary->CheckEntry(system_reading.text, system_reading.code) ==
                  EntryPresence::Present &&
              dictionary->CheckEntry(personal_reading.text,
                                     personal_reading.code) ==
                  EntryPresence::Absent,
          "Multi-reading fixture dictionary assumptions changed");

  auto baseline = query("dan");
  Require(baseline && baseline->Peek(), "Multi-reading fixture has no baseline");
  const string baseline_head = baseline->Peek()->text();

  Require(translator.user_dict()->UpdateEntry(system_reading, 20),
          "Cannot seed system reading entry");
  auto translation = query("dan");
  Require(translation && translation->Peek()->text() == baseline_head &&
              (!translation->Next() ||
               translation->Peek()->text() != system_reading.text),
          "System reading bypassed full-spelling exposure guard");

  Require(translator.user_dict()->UpdateEntry(personal_reading, 1),
          "Cannot seed personal reading entry");
  translation = query("dan");
  Require(translation && translation->Peek()->text() == baseline_head,
          "Multi-reading exposure replaced baseline head");
  Require(translation->Next() &&
              translation->Peek()->text() == personal_reading.text,
          "Personal reading was shadowed by higher-weight system reading");
  auto promoted = As<Phrase>(translation->Peek());
  Require(promoted && promoted->code() == personal_reading.code &&
              promoted->entry().is_abbreviated &&
              !promoted->entry().has_abbreviated_selection,
          "Exposed multi-reading phrase lost personal reading metadata");
  size_t occurrences = 1;
  for (size_t index = 0; translation->Next() && index < 512; ++index)
    occurrences += translation->Peek()->text() == personal_reading.text;
  Require(occurrences == 1, "Multi-reading exposed phrase duplicated in tail");
}

class TestContextualGrammar : public Grammar {
 public:
  explicit TestContextualGrammar(Config*) {}
  double Query(const string& context, const string& word, bool) override {
    if (context != "CTX")
      return 0.0;
    if (word == u8"\u5e38\u5e38")
      return 8.0;
    if (word == u8"\u4ece\u6b64")
      return 4.0;
    return 0.0;
  }
};

struct GrammarRegistryGuard {
  explicit GrammarRegistryGuard(ComponentBase* component) {
    Require(Registry::instance().Find("grammar") == nullptr,
            "Unexpected pre-registered grammar component");
    Registry::instance().Register("grammar", component);
  }
  ~GrammarRegistryGuard() { Registry::instance().Unregister("grammar"); }
};

void TestContextualAbbreviatedExposure(bool weight_ordered) {
  GrammarRegistryGuard guard(new Component<TestContextualGrammar>());
  the<Engine> engine(Engine::Create());
  auto* schema = new Schema("pinyin");
  schema->config()->SetBool("translator/weight_ordered", weight_ordered);
  schema->config()->SetBool("translator/contextual_suggestions", true);
  schema->config()->SetString(
      "translator/user_dict",
      "contextual_exposure_" + std::to_string(weight_ordered));
  engine->ApplySchema(schema);
  auto* context = engine->context();
  for (const string option : {"ascii_mode", "emoji", "traditionalization"})
    context->set_option(option, false);
  context->commit_history().Push(CommitRecord{"context", "CTX"});

  BudgetTranslator translator(engine.get());
  Syllabary syllabary;
  Require(translator.dictionary()->primary_table()->GetSyllabary(&syllabary),
          "Contextual fixture has no syllabary");
  map<string, SyllableId> ids;
  SyllableId id = 0;
  for (const auto& syllable : syllabary)
    ids.emplace(syllable, id++);
  auto entry = [&](const string& text, const vector<string>& syllables,
                   bool abbreviated) {
    DictEntry result;
    result.text = text;
    result.has_abbreviated_selection = abbreviated;
    for (const auto& syllable : syllables)
      result.code.push_back(ids.at(syllable));
    return result;
  };
  auto query = [&](const string& input) {
    context->Clear();
    context->set_input(input);
    Segment segment(0, input.size());
    segment.tags.insert("abc");
    return translator.Query(input, segment);
  };

  const string changchang = u8"\u5e38\u5e38";
  const string congci = u8"\u4ece\u6b64";
  const string chuncui = u8"\u7eaf\u7cb9";
  const string chichu = u8"\u5f73\u4e8d";

  auto reordered = query("cc");
  Require(reordered && reordered->Peek()->text() == changchang &&
              reordered->Next() && reordered->Peek()->text() == congci &&
              reordered->Next() && reordered->Peek()->text() == chuncui,
          "Contextual grammar did not reorder baseline cc candidates");

  Require(translator.user_dict()->UpdateEntry(
              entry(chichu, {"chi", "chu"}, false), 1) &&
              translator.user_dict()->UpdateEntry(
                  entry(congci, {"cong", "ci"}, true), 10) &&
              translator.user_dict()->UpdateEntry(
                  entry(changchang, {"chang", "chang"}, true), 8),
          "Cannot seed contextual exposure entries");

  auto exposed = query("cc");
  Require(exposed && exposed->Peek()->text() == changchang &&
              exposed->Next() && exposed->Peek()->text() == chichu &&
              exposed->Next() && exposed->Peek()->text() == congci &&
              exposed->Next() && exposed->Peek()->text() == chuncui,
          "Personal exposure did not align with contextual reordering");
  size_t occurrences = 1;
  for (size_t index = 0; exposed->Next() && index < 512; ++index)
    occurrences += exposed->Peek()->text() == chichu;
  Require(occurrences == 1, "Contextually exposed phrase duplicated in tail");
}

void TestAbbreviatedSelectionMetadata() {
  UserDbValue legacy("c=3 d=2 t=7");
  Require(!legacy.has_abbreviated_selection, "Legacy entry acquired abbreviation scope");
  legacy.has_abbreviated_selection = true;
  UserDbValue restored(legacy.Pack());
  Require(restored.commits == 3 && restored.dee == 2 && restored.tick == 7 &&
              restored.has_abbreviated_selection,
          "Abbreviation scope did not survive native serialization");
  Require(restored.Unpack("c=1 d=0 t=1") && !restored.has_abbreviated_selection,
          "Missing abbreviation scope retained a previous value");

  auto* component = UserDb::Require("userdb");
  Require(component != nullptr, "Native user database component is unavailable");
  an<Db> db(component->Create("abbreviation_scope_test"));
  UserDictionary dictionary("abbreviation_scope_test", db);
  Require(dictionary.Load(), "Native user dictionary did not load");
  DictEntry entry;
  entry.text = "scope";
  entry.custom_code = "test ";
  entry.has_abbreviated_selection = true;
  const string key = "test \tscope";
  string value;
  Require(dictionary.NewTransaction() && dictionary.UpdateEntry(entry, 1),
          "Scoped learning transaction failed");
  Require(dictionary.RevertRecentTransaction() && !db->Fetch(key, &value),
          "Undo retained abbreviation scope");
  Require(dictionary.UpdateEntry(entry, 1) && db->Fetch(key, &value) &&
              UserDbValue(value).has_abbreviated_selection,
          "Scoped selection was not saved");
  Require(dictionary.UpdateEntry(entry, -1) && db->Fetch(key, &value) &&
              !UserDbValue(value).has_abbreviated_selection,
          "Deletion retained abbreviation scope");
  entry.has_abbreviated_selection = false;
  Require(dictionary.UpdateEntry(entry, 1) && db->Fetch(key, &value) &&
              !UserDbValue(value).has_abbreviated_selection,
          "Full-spelling relearning revived abbreviation scope");

  UserDbImporter importer(db.get());
  Require(importer.Put(key, "c=4 d=2 t=7 a=1") && db->Fetch(key, &value) &&
              UserDbValue(value).has_abbreviated_selection,
          "Native import dropped abbreviation scope");
  Require(importer.Put(key, "c=-5 d=2 t=7 a=1") && db->Fetch(key, &value) &&
              !UserDbValue(value).has_abbreviated_selection,
          "Native import retained deleted abbreviation scope");
  Require(importer.Put(key, "c=6 d=2 t=7 a=1"), "Native import did not revive entry");
  UserDbMerger merger(db.get());
  Require(merger.Put(key, "c=7 d=2 t=7") && db->Fetch(key, &value) &&
              UserDbValue(value).has_abbreviated_selection,
          "Native merge dropped abbreviation scope");
  Require(merger.Put(key, "c=-8 d=2 t=7 a=1") && db->Fetch(key, &value) &&
              !UserDbValue(value).has_abbreviated_selection,
          "Native merge retained deleted abbreviation scope");
}

void TestFilteredUserEntries(bool weight_ordered, size_t remaining) {
  the<Engine> engine(Engine::Create());
  auto* schema = new Schema("pinyin");
  schema->config()->SetBool("translator/weight_ordered", weight_ordered);
  schema->config()->SetString("translator/user_dict",
      "filtered_user_" + std::to_string(weight_ordered) + "_" +
          std::to_string(remaining));
  engine->ApplySchema(schema);
  auto* context = engine->context();
  for (const string option : {"ascii_mode", "emoji", "traditionalization"})
    context->set_option(option, false);
  BudgetTranslator translator(engine.get());
  Syllabary syllabary;
  Require(translator.dictionary()->primary_table()->GetSyllabary(&syllabary),
          "Filtered user fixture has no syllabary");
  map<string, SyllableId> ids;
  SyllableId id = 0;
  for (const auto& syllable : syllabary)
    ids.emplace(syllable, id++);
  const vector<string> texts = {
      u8"\u559c\u7231\u4f60", u8"\u559c\u7231\u59ae"};
  for (size_t index = 0; index < remaining; ++index) {
    DictEntry entry;
    entry.text = texts[index];
    entry.has_abbreviated_selection = true;
    for (const string syllable : {"xi", "ai", "ni"})
      entry.code.push_back(ids.at(syllable));
    Require(translator.user_dict()->UpdateEntry(entry, 5 - index),
            "Cannot seed abbreviated user entry");
  }
  DictEntry full;
  full.text = u8"\u5148";
  full.code.push_back(ids.at("xian"));
  Require(translator.user_dict()->UpdateEntry(full, 100),
          "Cannot seed full-spelling user entry");
  context->set_input("xian");
  Segment segment(0, 4);
  segment.tags.insert("abc");
  auto translation = translator.Query("xian", segment);
  set<string> found;
  for (size_t index = 0; translation && !translation->exhausted() && index < 1024;
       ++index, translation->Next()) {
    auto phrase = As<Phrase>(Candidate::GetGenuineCandidate(translation->Peek()));
    if (phrase && phrase->entry().commit_count > 0 &&
        std::find(texts.begin(), texts.begin() + remaining, phrase->text()) !=
            texts.begin() + remaining)
      found.insert(phrase->text());
  }
  Require(found.size() == remaining,
          "Filtered abbreviation stream lost a personalized user entry");
}

void TestDefaultSentenceLimit() {
  the<Engine> engine(Engine::Create());
  engine->ApplySchema(new Schema("pinyin"));
  auto* context = engine->context();
  context->set_option("ascii_mode", false);
  context->set_option("emoji", false);
  context->set_option("traditionalization", false);
  context->set_input("zgnzmk");
  auto menu = context->composition().back().menu;
  Require(menu != nullptr, "Default sentence fixture has no menu");
  size_t sentences = 0;
  for (size_t index = 0; index < 256; ++index) {
    auto candidate = menu->GetCandidateAt(index);
    if (!candidate)
      break;
    if (candidate->type() == "sentence")
      ++sentences;
  }
  Require(sentences == 1, "Default max_sentences did not include the protected sentence");
}

void TestConfiguredSentenceLimits(int max_sentences, double cutoff, bool enabled) {
  the<Engine> engine(Engine::Create());
  auto* schema = new Schema("pinyin");
  schema->config()->SetInt("translator/max_sentences", max_sentences);
  schema->config()->SetDouble("translator/sentence_cutoff_threshold", cutoff);
  schema->config()->SetBool("translator/enable_sentence", enabled);
  engine->ApplySchema(schema);
  auto* context = engine->context();
  context->set_option("ascii_mode", false);
  context->set_option("emoji", false);
  context->set_option("traditionalization", false);
  context->set_input("zgnzmk");
  auto menu = context->composition().back().menu;
  Require(menu != nullptr, "Configured sentence fixture has no menu");
  size_t sentences = 0;
  for (size_t index = 0; index < 256; ++index) {
    auto candidate = menu->GetCandidateAt(index);
    if (!candidate)
      break;
    if (candidate->type() == "sentence")
      ++sentences;
  }
  const size_t output_limit = enabled ? std::min(std::max(1, max_sentences), 100) : 0;
  Require(sentences <= output_limit,
          "Actual menu bypassed max_sentences or enable_sentence");
  if (output_limit > 0) {
    Require(menu->GetCandidateAt(0)->text() ==
                u8"\u8fd9\u4e2a\u4f60\u600e\u4e48\u770b",
            "Configured limit replaced the protected sentence head");
    if (cutoff >= 1.0 && output_limit <= 3)
      Require(sentences == output_limit,
              "Configured multi-sentence search did not fill its allowance");
  }
}

void TestSystemHomophoneSurvivesLearnedEntry() {
  the<Engine> engine(Engine::Create());
  engine->ApplySchema(new Schema("pinyin"));
  auto* context = engine->context();
  context->set_option("ascii_mode", false);
  context->set_option("emoji", false);
  context->set_option("traditionalization", false);
  auto learn = [&](const string& input, const string& text) {
    context->set_input(input);
    auto menu = context->composition().back().menu;
    for (size_t index = 0; menu && index < 256; ++index) {
      auto candidate = menu->GetCandidateAt(index);
      if (!candidate)
        break;
      if (candidate->text() == text) {
        lime::ScopedExplicitLearningSelection selection(context, true);
        Require(context->Select(index), "Homophone fixture selection failed");
        Require(context->input().empty(), "Homophone fixture did not commit");
        return;
      }
    }
    throw std::runtime_error("Homophone fixture candidate was not found");
  };
  learn("rou", u8"\u63c9");
  learn("jiawode", u8"\u52a0\u6211\u7684");
  BudgetTranslator translator(engine.get());
  Require(translator.user_dict()->UpdateTickCount(10000),
          "Homophone fixture could not advance the user dictionary");
  context->set_input("jia'wo'de'r");
  Require(context->GetSelectedCandidate() &&
              context->GetSelectedCandidate()->text() ==
                  u8"\u52a0\u6211\u7684\u4eba",
          "Learned homophone excluded the higher-scoring system entry");
}

void TestDefaultConfirmationPreservesComponentWeights(int max_word_length) {
  the<Engine> engine(Engine::Create());
  auto* schema = new Schema("pinyin");
  schema->config()->SetInt("translator/max_word_length", max_word_length);
  engine->ApplySchema(schema);
  BudgetTranslator translator(engine.get());
  CommitEntry entry(&translator);
  vector<an<Phrase>> components;
  for (const string input : {"nande", "nandao"}) {
    Segment segment(0, input.size());
    segment.tags.insert("abc");
    auto translation = translator.Query(input, segment);
    Require(translation && !translation->exhausted(),
            "Component learning fixture has no translation");
    auto phrase = As<Phrase>(Candidate::GetGenuineCandidate(translation->Peek()));
    Require(phrase != nullptr, "Component learning fixture has no phrase");
    components.push_back(phrase);
    entry.AppendPhrase(phrase);
  }
  entry.commit_count = 0;
  Require(entry.elements.size() > 1 && entry.Length() > 2,
          "Component learning fixture must exceed the configured length limit");
  auto* user_dict = translator.user_dict();
  vector<string> codes;
  bool has_multi_syllable_component = false;
  for (const auto* element : entry.elements) {
    vector<string> syllables;
    Require(translator.dictionary()->Decode(element->code, &syllables),
            "Component learning fixture could not decode its component");
    string code;
    for (const auto& syllable : syllables)
      code += syllable + " ";
    Require(!code.empty(), "Component learning fixture has an empty code");
    code.pop_back();
    codes.push_back(std::move(code));
    has_multi_syllable_component |= element->code.size() > 1;
    Require(user_dict->UpdateEntry(*element, 1),
            "Component learning fixture could not seed a preference");
  }
  Require(has_multi_syllable_component,
          "Component learning fixture does not exercise element updates");
  auto preferences = [&]() {
    vector<std::tuple<string, int, double>> result;
    for (const auto& code : codes) {
      UserDictEntryIterator entries;
      Require(user_dict->LookupWords(&entries, code, false) > 0,
              "Component learning fixture lost its seeded preference");
      for (; !entries.exhausted(); entries.Next()) {
        auto element = entries.Peek();
        result.emplace_back(element->text, element->commit_count, element->weight);
      }
    }
    return result;
  };
  const auto before = preferences();
  for (int repeat = 0; repeat < 5; ++repeat)
    Require(translator.SaveCommitEntry(entry), "Default commit entry was not handled");
  Require(preferences() == before,
          "Default confirmation changed existing component preferences");
  entry.commit_count = 1;
  Require(translator.SaveCommitEntry(entry), "Explicit commit entry was not handled");
  Require(preferences() != before,
          "Explicit sentence selection did not update existing components");
}

int main(int argc, char** argv) {
  if (argc != 3)
    return 2;
  const string shared = std::filesystem::absolute(argv[1]).string();
  const string user = std::filesystem::absolute(argv[2]).string();
  const string prebuilt = shared + "/build";
  const string staging = user + "/build";
  std::filesystem::create_directories(staging);
  auto* api = rime_get_api();
  RIME_STRUCT(RimeTraits, traits);
  traits.shared_data_dir = shared.c_str();
  traits.user_data_dir = user.c_str();
  traits.prebuilt_data_dir = prebuilt.c_str();
  traits.staging_dir = staging.c_str();
  traits.app_name = "rime.lime_engine_regression";
  traits.min_log_level = 3;
  traits.log_dir = user.c_str();
  api->setup(&traits);
  api->initialize(&traits);
  for (const bool weight_ordered : {false, true}) {
    TestFilteredUserEntries(weight_ordered, 1);
    TestFilteredUserEntries(weight_ordered, 2);
    TestPersonalPhraseExposure(weight_ordered, false);
    TestPersonalPhraseExposure(weight_ordered, true);
    TestSystemWordAbbreviatedExposure(weight_ordered, false);
    TestSystemWordAbbreviatedExposure(weight_ordered, true);
    TestSameTextMultiReadingExposure(weight_ordered);
    TestContextualAbbreviatedExposure(weight_ordered);
  }
  TestAddEntryIfAbsent(user);
  TestDefaultSentenceLimit();
  TestConfiguredSentenceLimits(0, 1.0, true);
  TestConfiguredSentenceLimits(1, 1.0, true);
  TestConfiguredSentenceLimits(3, 1.0, true);
  TestConfiguredSentenceLimits(8, 0.0, true);
  TestConfiguredSentenceLimits(8, 0.1, true);
  TestConfiguredSentenceLimits(3, 1.0, false);
  TestDefaultConfirmationPreservesComponentWeights(0);
  TestDefaultConfirmationPreservesComponentWeights(2);
  {
    the<Engine> engine(Engine::Create());
    auto* schema = new Schema("pinyin");
    schema->config()->SetInt("translator/max_sentences", 64);
    schema->config()->SetDouble("translator/sentence_cutoff_threshold", 1.0);
    schema->config()->SetBool("translator/enable_sentence", true);
    engine->ApplySchema(schema);
    auto* context = engine->context();
    context->set_option("ascii_mode", false);
    context->set_option("emoji", false);
    context->set_option("traditionalization", false);
    context->set_input("jdcm");
    BudgetTranslator translator(engine.get());
    Syllabifier syllabifier("' ", true, false);
    SyllableGraph graph;
    auto* dictionary = translator.dictionary();
    syllabifier.BuildSyllableGraph("wxzghj", *dictionary->prism(), &graph);
    auto original = dictionary->Lookup(graph, 0);
    auto control = dictionary->Lookup(graph, 0);
    Require(original && control, "Native iterator fixture did not match words");
    for (auto& group : *original) {
      auto snapshot = group.second.Clone();
      for (size_t index = 0; index < 64 && !snapshot.exhausted(); ++index)
        snapshot.Next();
      auto& expected = control->at(group.first);
      for (size_t index = 0; index < 16 && !expected.exhausted(); ++index) {
        Require(!group.second.exhausted() &&
                    group.second.Peek()->text == expected.Peek()->text &&
                    group.second.Peek()->code == expected.Peek()->code,
                "Scanning a snapshot mutated the original dictionary iterator");
        group.second.Next();
        expected.Next();
      }
    }
    auto query = [&]() {
      Segment segment(0, context->input().size());
      segment.tags.insert("abc");
      return translator.Query(context->input(), segment);
    };
    auto first = query();
    Require(first && !first->exhausted(), "Initial query lost complete words");
    Require(first->Peek()->text() == u8"\u6781\u5ea6\u8d85\u5356",
            "Sentence construction unconditionally replaced the complete word");
    bool found_sentence = false;
    for (size_t index = 0; index < 256 && !first->exhausted(); ++index) {
      auto candidate = first->Peek();
      if (candidate && candidate->type() == "sentence") {
        Require(candidate->start() == 0 && candidate->end() == 4,
                "Composed candidate lost its input span");
        found_sentence = true;
      }
      first->Next();
    }
    Require(found_sentence,
            "Complete dictionary words still block composition");
    auto budget = translator.budget();
    Require(budget && budget->positions_remaining < 48,
            "Abbreviation search did not consume its budget");
    const auto positions = budget->positions_remaining;
    auto second = query();
    Require(second && translator.budget() == budget &&
                budget->positions_remaining <= positions,
            "Repeated query replenished the composition budget");
    budget->positions_remaining = 0;
    budget->expansions_remaining = 0;
    budget->system_lookup = {0, 0};
    budget->user_lookup = {0, 0};
    auto exhausted = query();
    Require(exhausted && exhausted->Peek() && translator.budget() == budget &&
                !budget->expansions_remaining,
            "Budget exhaustion removed direct words or reset the allowance");
    Require(context->RefreshNonConfirmedComposition(),
            "Identical input did not refresh the actual composition");
    auto refreshed = query();
    Require(refreshed && translator.budget() != budget &&
                translator.budget()->expansions_remaining > 0,
            "Identical input refresh did not create a new budget");
    budget = translator.budget();
    context->set_caret_pos(2);
    query();
    Require(translator.budget() != budget,
            "Caret recomposition reused a stale budget");
    budget = translator.budget();
    context->Clear();
    context->set_input("jdcm");
    auto restarted = query();
    Require(restarted && translator.budget() != budget,
            "Clearing and retyping reused a stale budget");
    lime::set_user_dict_writes_enabled(false);
    auto menu = context->composition().back().menu;
    Require(menu != nullptr, "Actual engine did not provide a menu");
    string committed;
    auto connection =
        engine->sink().connect([&](const string& text) { committed += text; });
    bool selected = false;
    for (size_t index = 0; index < 256; ++index) {
      auto candidate = menu->GetCandidateAt(index);
      if (!candidate)
        break;
      if (candidate->type() != "sentence")
        continue;
      const auto expected_text = candidate->text();
      Require(context->Select(index), "Actual menu candidate selection failed");
      Require(committed == expected_text && context->input().empty(),
              "Selecting a composed candidate committed a different result");
      selected = true;
      break;
    }
    connection.disconnect();
    lime::set_user_dict_writes_enabled(true);
    Require(selected, "Actual menu dropped composed candidates");
    context->set_input("zgnzmk");
    Require(context->GetSelectedCandidate() &&
                context->GetSelectedCandidate()->text() ==
                    u8"\u8fd9\u4e2a\u4f60\u600e\u4e48\u770b",
            "Expanded search replaced the deployed sentence head");
    context->Clear();
    context->set_input("jidianchumen");
    Require(context->GetSelectedCandidate() &&
                context->GetSelectedCandidate()->text() ==
                    u8"\u51e0\u70b9\u51fa\u95e8",
            "Abbreviation search changed a complete spelling result");
    context->Clear();
    context->set_input("wxzghj");
    menu = context->composition().back().menu;
    bool found_target = false;
    for (size_t index = 0; index < 256; ++index) {
      auto candidate = menu->GetCandidateAt(index);
      if (!candidate)
        break;
      if (candidate->text() == u8"\u6211\u73b0\u5728\u521a\u56de\u5bb6") {
        Require(candidate->start() == 0 && candidate->end() == 6,
                "Long abbreviation target lost its input coverage");
        found_target = true;
        break;
      }
    }
    Require(found_target, "Long abbreviation target was pruned from the menu");
  }
  TestSystemHomophoneSurvivesLearnedEntry();
  TestAbbreviatedSelectionMetadata();
  api->finalize();
  std::cout << "PASS native composition budget and exhaustion scenarios\n";
}

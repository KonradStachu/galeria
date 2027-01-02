#include "reader.h"

#include <algorithm>
#include <cmath>

#include "ggml-backend.h"
#include "llama.h"
#include "mtmd-helper.h"
#include "mtmd.h"

namespace {
constexpr int CONTEXT = 12288;
constexpr int BATCH = 512;
// the text, and questions asked at the same time
constexpr int SEQUENCES = 9;

// the model answers at once, without thinking aloud
const std::string ASKED = "<|im_start|>user\n";
const std::string ANSWER = "<|im_end|>\n<|im_start|>assistant\n<think>\n\n</think>\n\n";

struct Batch {
    llama_batch rows;

    explicit Batch(int size) : rows(llama_batch_init(size, 0, 1)) {}

    ~Batch() { llama_batch_free(rows); }

    void add(llama_token token, int place, int sequence, bool is_asked) {
        const int i = rows.n_tokens++;
        rows.token[i] = token;
        rows.pos[i] = place;
        rows.n_seq_id[i] = 1;
        rows.seq_id[i][0] = sequence;
        rows.logits[i] = is_asked;
    }
};
}

std::unique_ptr<Reader> Reader::open(const std::string & path, const std::string & eyes_path, int threads, std::string & error) {
    std::unique_ptr<Reader> reader(new Reader());
    // without the part for this processor nothing can be loaded
    if (!ggml_backend_dev_by_type(GGML_BACKEND_DEVICE_TYPE_CPU)) {
        error = "processor";
        return nullptr;
    }
    auto model_params = llama_model_default_params();
    model_params.n_gpu_layers = 0;
    reader->model = llama_model_load_from_file(path.c_str(), model_params);
    if (!reader->model) {
        error = "model";
        return nullptr;
    }
    reader->words = llama_model_get_vocab(reader->model);

    auto params = llama_context_default_params();
    params.n_ctx = CONTEXT;
    params.n_batch = BATCH;
    params.n_ubatch = BATCH;
    params.n_seq_max = SEQUENCES;
    params.kv_unified = true;
    params.n_threads = threads;
    params.n_threads_batch = threads;
    params.no_perf = true;
    params.abort_callback = [](void * self) { return static_cast<Reader *>(self)->stopped.load(); };
    params.abort_callback_data = reader.get();
    reader->context = llama_init_from_model(reader->model, params);
    if (!reader->context) {
        error = "memory";
        return nullptr;
    }

    auto eyes_params = mtmd_context_params_default();
    eyes_params.use_gpu = false;
    eyes_params.print_timings = false;
    eyes_params.n_threads = threads;
    eyes_params.warmup = false;
    // looking at a page takes long and cannot be given up otherwise. Asked about each step, and only some are waited for, which costs nothing
    eyes_params.cb_eval = [](ggml_tensor *, bool is_asking, void * self) {
        auto * reader = static_cast<Reader *>(self);
        return is_asking ? ++reader->steps % 32 == 0 : !reader->stopped.load();
    };
    eyes_params.cb_eval_user_data = reader.get();
    reader->eyes = mtmd_init_from_file(eyes_path.c_str(), reader->model, eyes_params);
    if (!reader->eyes || !mtmd_support_vision(reader->eyes)) {
        error = "eyes";
        return nullptr;
    }
    return reader;
}

Reader::~Reader() {
    if (eyes) mtmd_free(eyes);
    if (context) llama_free(context);
    if (model) llama_model_free(model);
}

std::vector<int> Reader::split(const std::string & text, bool with_marks) const {
    std::vector<llama_token> tokens(text.size() + 8);
    const int count = llama_tokenize(words, text.c_str(), (int) text.size(), tokens.data(), (int) tokens.size(), false, with_marks);
    tokens.resize(std::max(0, count));
    return tokens;
}

bool Reader::feed(const std::vector<int> & tokens, int from, int sequence, bool needs_answer) {
    for (size_t start = 0; start < tokens.size(); start += BATCH) {
        Batch batch(BATCH);
        const size_t end = std::min(tokens.size(), start + BATCH);
        for (size_t i = start; i < end; i++) batch.add(tokens[i], from + (int) i, sequence, needs_answer && i + 1 == tokens.size());
        if (stopped || llama_decode(context, batch.rows) != 0) return false;
    }
    return true;
}

std::string Reader::read(const std::vector<Page> & pages, const std::string & question, int most_tokens, const std::function<void(float)> & progress) {
    llama_memory_clear(llama_get_memory(context), true);
    std::string prompt = ASKED;
    std::vector<mtmd_bitmap *> pictures;
    for (size_t i = 0; i < pages.size(); i++) {
        prompt += "Page " + std::to_string(i + 1) + ": " + mtmd_get_marker(eyes) + "\n";
        pictures.push_back(mtmd_bitmap_init(pages[i].width, pages[i].height, pages[i].pixels.data()));
    }
    prompt += question + ANSWER;
    mtmd_input_text input{};
    input.text = prompt.c_str();
    input.text_len = prompt.size();
    input.add_special = true;
    input.parse_special = true;
    std::unique_ptr<mtmd_input_chunks, decltype(&mtmd_input_chunks_free)> chunks(mtmd_input_chunks_init(), mtmd_input_chunks_free);
    const int failed = mtmd_tokenize(eyes, chunks.get(), &input, const_cast<const mtmd_bitmap **>(pictures.data()), pictures.size());
    for (auto * picture : pictures) mtmd_bitmap_free(picture);
    if (failed || mtmd_helper_get_n_tokens(chunks.get()) + most_tokens > CONTEXT) return "";

    llama_pos place = 0;
    const size_t count = mtmd_input_chunks_size(chunks.get());
    // the words between pages take no time
    size_t seen = 0;
    for (size_t i = 0; i < count; i++) {
        if (stopped || mtmd_helper_eval_chunk_single(eyes, context, mtmd_input_chunks_get(chunks.get(), i), place, 0, BATCH, i + 1 == count, &place)) return "";
        // what was seen of a page given up is worth nothing
        if (stopped) return "";
        if (mtmd_input_chunk_get_type(mtmd_input_chunks_get(chunks.get(), i)) == MTMD_INPUT_CHUNK_TYPE_IMAGE) progress((float) ++seen / pages.size());
    }

    std::unique_ptr<llama_sampler, decltype(&llama_sampler_free)> choice(llama_sampler_chain_init(llama_sampler_chain_default_params()), llama_sampler_free);
    // without this it may say the same over and over
    llama_sampler_chain_add(choice.get(), llama_sampler_init_penalties(llama_vocab_n_tokens(words), 128, 1.08f, 0, 0));
    llama_sampler_chain_add(choice.get(), llama_sampler_init_greedy());
    std::string answer;
    for (int i = 0; i < most_tokens; i++) {
        const llama_token token = llama_sampler_sample(choice.get(), context, -1);
        if (llama_vocab_is_eog(words, token)) break;
        char piece[256];
        const int length = llama_token_to_piece(words, token, piece, sizeof(piece), 0, false);
        if (length > 0) answer.append(piece, length);
        if (!feed({token}, place++, 0, true)) return "";
    }
    return answer;
}

std::vector<float> Reader::judge(const std::string & text, const std::vector<std::string> & questions) {
    auto * memory = llama_get_memory(context);
    llama_memory_clear(memory, true);
    const auto before = split(ASKED + text + "\n", true);
    if (!feed(before, 0, 0, false)) return {};

    std::vector<int> yes, no;
    for (const char * word : {"Yes", "yes", " yes", " Yes"}) if (const auto one = split(word, false); one.size() == 1) yes.push_back(one[0]);
    for (const char * word : {"No", "no", " no", " No"}) if (const auto one = split(word, false); one.size() == 1) no.push_back(one[0]);
    std::vector<float> answers;
    for (size_t start = 0; start < questions.size();) {
        Batch batch(BATCH);
        std::vector<int> ends;
        for (int sequence = 1; sequence < SEQUENCES && start < questions.size(); sequence++) {
            const auto tokens = split(questions[start] + ANSWER, true);
            if (batch.rows.n_tokens + (int) tokens.size() > BATCH) break;
            llama_memory_seq_cp(memory, 0, sequence, -1, -1);
            for (size_t i = 0; i < tokens.size(); i++) batch.add(tokens[i], (int) (before.size() + i), sequence, i + 1 == tokens.size());
            ends.push_back(batch.rows.n_tokens - 1);
            start++;
        }
        if (ends.empty() || stopped || llama_decode(context, batch.rows) != 0) return {};
        const int size = llama_vocab_n_tokens(words);
        for (const int end : ends) {
            const float * odds = llama_get_logits_ith(context, end);
            const float most = *std::max_element(odds, odds + size);
            auto sum = [&](const std::vector<int> & tokens) {
                float all = 1e-9f;
                for (const int token : tokens) all += std::exp(odds[token] - most);
                return std::log(all);
            };
            answers.push_back(sum(yes) - sum(no));
        }
        for (int sequence = 1; sequence < SEQUENCES; sequence++) llama_memory_seq_rm(memory, sequence, -1, -1);
    }
    return answers;
}

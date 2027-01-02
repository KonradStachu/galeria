#pragma once

#include <atomic>
#include <functional>
#include <memory>
#include <string>
#include <vector>

struct llama_model;
struct llama_context;
struct llama_vocab;
struct mtmd_context;

/** One page, three bytes for each pixel: red, green, blue. */
struct Page {
    int width;
    int height;
    std::vector<unsigned char> pixels;
};

/** A language model that also sees pictures. Reads a few pages at once and answers about them. Not for several threads at a time. */
class Reader {
public:
    /** Null when a file is not a model, or there is too little memory. */
    static std::unique_ptr<Reader> open(const std::string & model, const std::string & eyes, int threads, std::string & error);

    ~Reader();

    /** What the model writes about [pages] when asked [question]. Progress goes from 0 to 1 over the pages, writing is not in it. Empty when stopped. */
    std::string read(const std::vector<Page> & pages, const std::string & question, int most_tokens, const std::function<void(float)> & progress);

    /**
     * For each of [questions] asked after the same [text]: how much likelier "yes" is than "no", as a logarithm.
     * The text is read only once. Empty when stopped.
     */
    std::vector<float> judge(const std::string & text, const std::vector<std::string> & questions);

    /** From any thread. Whatever is being done ends soon after. */
    void stop() { stopped = true; }

private:
    Reader() = default;
    bool feed(const std::vector<int> & tokens, int from, int sequence, bool needs_answer);
    std::vector<int> split(const std::string & text, bool with_marks) const;

    llama_model * model = nullptr;
    llama_context * context = nullptr;
    mtmd_context * eyes = nullptr;
    const llama_vocab * words = nullptr;
    std::atomic<bool> stopped{false};
    int steps = 0;
};

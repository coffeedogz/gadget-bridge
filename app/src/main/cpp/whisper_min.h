#pragma once
// Minimal ABI-compatible subset of whisper.cpp v1.7.5's whisper.h.
// Only the declarations needed to call the already-loaded libwhisper.so
// through dlsym(). Keep this layout in sync with the bundled whisper.cpp.
#include <cstdint>
#include <cstddef>

struct whisper_context;
struct whisper_state;

typedef int32_t whisper_token;

typedef struct whisper_token_data {
    whisper_token id;
    whisper_token tid;
    float p;
    float plog;
    float pt;
    float ptsum;
    int64_t t0;
    int64_t t1;
    int64_t t_dtw;
    float vlen;
} whisper_token_data;

typedef struct whisper_grammar_element {
    int type;
    uint32_t value;
} whisper_grammar_element;

enum whisper_sampling_strategy {
    WHISPER_SAMPLING_GREEDY = 0,
    WHISPER_SAMPLING_BEAM_SEARCH = 1,
};

typedef void (*whisper_new_segment_callback)(struct whisper_context * ctx, struct whisper_state * state, int n_new, void * user_data);
typedef void (*whisper_progress_callback)(struct whisper_context * ctx, struct whisper_state * state, int progress, void * user_data);
typedef bool (*whisper_encoder_begin_callback)(struct whisper_context * ctx, struct whisper_state * state, void * user_data);
typedef bool (*ggml_abort_callback)(void * data);
typedef void (*whisper_logits_filter_callback)(struct whisper_context * ctx, struct whisper_state * state, const whisper_token_data * tokens, int n_tokens, float * logits, void * user_data);

typedef struct whisper_full_params {
    enum whisper_sampling_strategy strategy;
    int n_threads;
    int n_max_text_ctx;
    int offset_ms;
    int duration_ms;
    bool translate;
    bool no_context;
    bool no_timestamps;
    bool single_segment;
    bool print_special;
    bool print_progress;
    bool print_realtime;
    bool print_timestamps;
    bool token_timestamps;
    float thold_pt;
    float thold_ptsum;
    int max_len;
    bool split_on_word;
    int max_tokens;
    bool debug_mode;
    int audio_ctx;
    bool tdrz_enable;
    const char * suppress_regex;
    const char * initial_prompt;
    const whisper_token * prompt_tokens;
    int prompt_n_tokens;
    const char * language;
    bool detect_language;
    bool suppress_blank;
    bool suppress_nst;
    float temperature;
    float max_initial_ts;
    float length_penalty;
    float temperature_inc;
    float entropy_thold;
    float logprob_thold;
    float no_speech_thold;
    struct { int best_of; } greedy;
    struct { int beam_size; float patience; } beam_search;
    whisper_new_segment_callback new_segment_callback;
    void * new_segment_callback_user_data;
    whisper_progress_callback progress_callback;
    void * progress_callback_user_data;
    whisper_encoder_begin_callback encoder_begin_callback;
    void * encoder_begin_callback_user_data;
    ggml_abort_callback abort_callback;
    void * abort_callback_user_data;
    whisper_logits_filter_callback logits_filter_callback;
    void * logits_filter_callback_user_data;
    const whisper_grammar_element ** grammar_rules;
    size_t n_grammar_rules;
    size_t i_start_rule;
    float grammar_penalty;
} whisper_full_params;

typedef whisper_full_params (*fn_whisper_full_default_params)(enum whisper_sampling_strategy);
typedef int (*fn_whisper_full)(struct whisper_context *, whisper_full_params, const float *, int);
typedef int (*fn_whisper_full_n_segments)(struct whisper_context *);
typedef int (*fn_whisper_full_n_tokens)(struct whisper_context *, int);
typedef const char * (*fn_whisper_full_get_segment_text)(struct whisper_context *, int);
typedef int64_t (*fn_whisper_full_get_segment_t0)(struct whisper_context *, int);
typedef int64_t (*fn_whisper_full_get_segment_t1)(struct whisper_context *, int);
typedef const char * (*fn_whisper_full_get_token_text)(struct whisper_context *, int, int);
typedef float (*fn_whisper_full_get_token_p)(struct whisper_context *, int, int);
typedef whisper_token (*fn_whisper_full_get_token_id)(struct whisper_context *, int, int);

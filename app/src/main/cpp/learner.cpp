#include <jni.h>

#include <algorithm>
#include <cmath>
#include <vector>

/*
 * The same steps as in Learner.kt, many times faster: several rules are learned in one go over the examples, so each example is taken
 * from the memory once for all of them, and the processor works on many numbers at a time.
 */
namespace {
struct Rule {
    std::vector<float> w, slope;
    float trust, bias;
    float yes = 0, no = 0;
};

float dot(const float * a, const float * b, int size) {
    float sum = 0;
    for (int i = 0; i < size; i++) sum += a[i] * b[i];
    return sum;
}
}

/** Rule k learns from all examples but those with the fold k. Returns the weights of each rule, followed by its trust and bias. */
extern "C" JNIEXPORT jfloatArray JNICALL
Java_org_fossify_gallery_extras_NativeLearner_fit(JNIEnv * env, jclass, jfloatArray all_x, jfloatArray all_prior, jfloatArray all_weight, jbooleanArray all_yes, jintArray all_fold,
                                                  jint count, jfloat trust, jfloat bias, jint steps, jfloat scale) {
    const int n = env->GetArrayLength(all_prior);
    const int size = n ? env->GetArrayLength(all_x) / n : 0;
    std::vector<float> x((size_t) n * size), prior(n), weight(n);
    std::vector<jboolean> is_yes(n);
    std::vector<jint> fold(n);
    env->GetFloatArrayRegion(all_x, 0, n * size, x.data());
    env->GetFloatArrayRegion(all_prior, 0, n, prior.data());
    env->GetFloatArrayRegion(all_weight, 0, n, weight.data());
    env->GetBooleanArrayRegion(all_yes, 0, n, is_yes.data());
    env->GetIntArrayRegion(all_fold, 0, n, fold.data());

    std::vector<Rule> rules(count);
    for (int k = 0; k < count; k++) {
        auto & rule = rules[k];
        rule.w.assign(size, 0.0f);
        rule.slope.assign(size, 0.0f);
        rule.trust = trust;
        rule.bias = bias;
        for (int i = 0; i < n; i++) if (fold[i] != k) (is_yes[i] ? rule.yes : rule.no) += weight[i];
        rule.yes = std::max(rule.yes, 1e-6f);
        rule.no = std::max(rule.no, 1e-6f);
    }
    std::vector<float> for_trust(count), for_bias(count);
    for (int step = 0; step < steps; step++) {
        for (int k = 0; k < count; k++) {
            std::fill(rules[k].slope.begin(), rules[k].slope.end(), 0.0f);
            for_trust[k] = for_bias[k] = 0;
        }
        for (int i = 0; i < n; i++) {
            const float * row = x.data() + (size_t) i * size;
            for (int k = 0; k < count; k++) {
                if (fold[i] == k) continue;
                auto & rule = rules[k];
                const float p = 1 / (1 + std::exp(-(dot(rule.w.data(), row, size) * scale + rule.trust * prior[i] + rule.bias)));
                const float error = (p - (is_yes[i] ? 1.0f : 0.0f)) * weight[i] * 0.5f / (is_yes[i] ? rule.yes : rule.no);
                if (std::fabs(error) < 1e-7f) continue;
                float * slope = rule.slope.data();
                for (int j = 0; j < size; j++) slope[j] += error * row[j];
                for_trust[k] += error * prior[i];
                for_bias[k] += error;
            }
        }
        for (int k = 0; k < count; k++) {
            auto & rule = rules[k];
            for (int j = 0; j < size; j++) rule.w[j] -= 6.0f * (rule.slope[j] + 0.02f * rule.w[j]);
            rule.trust -= 0.1f * (for_trust[k] + 0.05f * (rule.trust - trust));
            rule.bias -= 0.5f * (for_bias[k] + 0.05f * (rule.bias - bias));
        }
    }

    jfloatArray result = env->NewFloatArray(count * (size + 2));
    if (!result) return nullptr;
    for (int k = 0; k < count; k++) {
        env->SetFloatArrayRegion(result, k * (size + 2), size, rules[k].w.data());
        const float rest[] = {rules[k].trust, rules[k].bias};
        env->SetFloatArrayRegion(result, k * (size + 2) + size, 2, rest);
    }
    return result;
}

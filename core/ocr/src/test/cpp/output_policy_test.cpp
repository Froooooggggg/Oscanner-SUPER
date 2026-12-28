// Compile with clang++ -std=c++17 -fsyntax-only output_policy_test.cpp
#include "../../main/cpp/output_policy.h"

static_assert(scanner::output_budget(8192, 560) == 7631);
static_assert(scanner::output_budget(4096, 1024) > 2048);
static_assert(scanner::output_budget(4096, 4095) == 0);
static_assert(scanner::output_budget(4096, 5000) == 0);

constexpr bool checks() {
    int tokens[3072] = {};
    for (int i = 0; i < 3072; ++i) {
        tokens[i] = i % 73;
        if (scanner::repeated_period(tokens, i + 1)) return false;
    }
    for (int i = 2560; i < 3072; ++i) tokens[i] = i % 64;
    if (scanner::repeated_period(tokens, 3072) != 64) return false;
    tokens[2560] = -1;
    if (scanner::repeated_period(tokens, 3072)) return false;
    for (int i = 0; i < 512; ++i) tokens[i] = 1;
    return !scanner::repeated_period(tokens, 511) && scanner::repeated_period(tokens, 512) == 1;
}
static_assert(checks());

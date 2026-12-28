#pragma once

namespace scanner {
constexpr int output_budget(int capacity, unsigned long long input) {
    return capacity > 1 && input < static_cast<unsigned>(capacity - 1)
        ? capacity - 1 - static_cast<int>(input) : 0;
}

// Require at least eight identical cycles across 512 consecutive tokens.
// Matching a few recurring formulas or table headers is insufficient.
template<class Token>
constexpr int repeated_period(const Token * tokens, int count) {
    if (count < 512 || count % 64 != 0) return 0;
    for (int period = 1; period <= 64; ++period) {
        int i = count - 1;
        while (i >= count - 512 + period && tokens[i] == tokens[i - period]) --i;
        if (i < count - 512 + period) return period;
    }
    return 0;
}
}

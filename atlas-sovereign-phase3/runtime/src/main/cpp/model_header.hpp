#ifndef ATLAS_MODEL_HEADER_HPP
#define ATLAS_MODEL_HEADER_HPP
#include <cstddef>
#include <cstdint>
namespace atlas {
enum class HeaderStatus : int { Ok=0, Truncated=1, Magic=2, Version=3, Counts=4 };
struct Header { HeaderStatus status; uint64_t version; uint64_t tensors; uint64_t metadata; };
Header inspect_header(const uint8_t* data, std::size_t length) noexcept;
}
#endif

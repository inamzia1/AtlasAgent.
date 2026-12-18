#include "model_header.hpp"
namespace atlas {
static uint64_t little(const uint8_t* data, unsigned count) noexcept {
    uint64_t value=0;
    for(unsigned i=0;i<count;i++) value |= static_cast<uint64_t>(data[i]) << (8U*i);
    return value;
}
Header inspect_header(const uint8_t* data, std::size_t length) noexcept {
    if(data==nullptr || length<24) return {HeaderStatus::Truncated,0,0,0};
    if(data[0]!='G'||data[1]!='G'||data[2]!='U'||data[3]!='F') return {HeaderStatus::Magic,0,0,0};
    const uint64_t v=little(data+4,4), t=little(data+8,8), m=little(data+16,8);
    if(v!=2 && v!=3) return {HeaderStatus::Version,v,0,0};
    // Atlas accepts only little-endian GGUF v2/v3 with bounded, nonzero tensor counts.
    // Bounds are a preflight policy, not a full format parser.
    if(t==0 || t>1000000 || m>1000000) return {HeaderStatus::Counts,v,0,0};
    return {HeaderStatus::Ok,v,t,m};
}
}

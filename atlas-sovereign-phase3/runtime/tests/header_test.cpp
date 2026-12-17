#include "../src/main/cpp/model_header.hpp"
#include <array>
#include <cassert>
#include <iostream>
using atlas::HeaderStatus;
int main(){
    std::array<uint8_t,24> valid={'G','G','U','F',3,0,0,0,1,0,0,0,0,0,0,0,2,0,0,0,0,0,0,0};
    auto h=atlas::inspect_header(valid.data(),valid.size());
    assert(h.status==HeaderStatus::Ok && h.version==3 && h.tensors==1 && h.metadata==2);
    auto v2=valid; v2[4]=2; assert(atlas::inspect_header(v2.data(),24).status==HeaderStatus::Ok);
    assert(atlas::inspect_header(nullptr,0).status==HeaderStatus::Truncated);
    assert(atlas::inspect_header(valid.data(),23).status==HeaderStatus::Truncated);
    auto bad=valid; bad[0]='X'; assert(atlas::inspect_header(bad.data(),24).status==HeaderStatus::Magic);
    auto version=valid; version[4]=99; assert(atlas::inspect_header(version.data(),24).status==HeaderStatus::Version);
    auto count=valid; count[8]=0; assert(atlas::inspect_header(count.data(),24).status==HeaderStatus::Counts);
    auto huge=valid; huge[15]=0x80; assert(atlas::inspect_header(huge.data(),24).status==HeaderStatus::Counts);
    auto meta=valid;meta[23]=0xff;assert(atlas::inspect_header(meta.data(),24).status==HeaderStatus::Counts);
    std::cout<<"9 native preflight tests passed\n";
}

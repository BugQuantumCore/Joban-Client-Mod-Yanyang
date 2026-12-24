#include <mtr/script.hpp>
#include <memory>
struct LiftState {
    int lastFloor=-1;
    std::shared_ptr<mtr::Api> api;
    mtr::Api::Object label;
};
struct LiftIndicator : mtr::LiftScript<LiftState> {
    static constexpr auto ID="demo:lift_indicator";
    void render(mtr::LiftContext& ctx,LiftState& state,const mtr::Lift& lift) override {
        if (!state.api) {
            state.api=std::make_shared<mtr::Api>(ctx.input());
            state.label=state.api->call("TextUtil","cycleString",{"Lift"});
        }
        mtr::Api& api=*state.api;
        auto floors=api.wrapper().call("getFloors");
        api.context().call("setDebugInfo",{"floors",floors.call("size")});
        for(int i=0;i<lift.floor_count();i++) if(lift.floor(i).current_floor) state.lastFloor=i;
    }
};
MTR_REGISTER_LIFT_SCRIPT(LiftIndicator)

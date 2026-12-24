#pragma once
#include "mtr_native.h"
#include "detail/json.hpp"
#include <array>
#include <cstdint>
#include <cstring>
#include <functional>
#include <initializer_list>
#include <memory>
#include <stdexcept>
#include <string>

namespace mtr {
using Json = nlohmann::json;

namespace detail {

inline void fast_push_u8(std::string& out, uint8_t value) { out.push_back(static_cast<char>(value)); }
inline void fast_push_i32(std::string& out, int32_t value) {
    for (int i = 3; i >= 0; --i) out.push_back(static_cast<char>((static_cast<uint32_t>(value) >> (i * 8)) & 0xFF));
}
inline void fast_push_i64(std::string& out, int64_t value) {
    const uint64_t v = static_cast<uint64_t>(value);
    for (int i = 7; i >= 0; --i) out.push_back(static_cast<char>((v >> (i * 8)) & 0xFF));
}
inline void fast_push_string(std::string& out, const std::string& text) {
    fast_push_i32(out, static_cast<int32_t>(text.size()));
    out.append(text);
}
inline bool fast_read_handle(const Json& value, int64_t& out) {
    try {
        if (value.is_string()) { out = std::stoll(value.get<std::string>()); return true; }
        if (value.is_number_integer() || value.is_number_unsigned()) { out = value.get<int64_t>(); return true; }
    } catch (...) {}
    return false;
}
inline bool fast_encode_value(std::string& out, const Json& value, int depth) {
    if (depth > 8) return false;
    if (value.is_null()) { fast_push_u8(out, 0); return true; }
    if (value.is_boolean()) { fast_push_u8(out, value.get<bool>() ? 2 : 1); return true; }
    if (value.is_number_integer()) { fast_push_u8(out, 3); fast_push_i64(out, value.get<int64_t>()); return true; }
    if (value.is_number_float()) {
        const double d = value.get<double>();
        uint64_t bits = 0;
        std::memcpy(&bits, &d, sizeof(bits));
        fast_push_u8(out, 4);
        fast_push_i64(out, static_cast<int64_t>(bits));
        return true;
    }
    if (value.is_string()) { fast_push_u8(out, 5); fast_push_string(out, value.get<std::string>()); return true; }
    if (value.is_array()) {
        if (value.size() > 65535) return false;
        fast_push_u8(out, 7);
        fast_push_i32(out, static_cast<int32_t>(value.size()));
        for (const auto& item : value) if (!fast_encode_value(out, item, depth + 1)) return false;
        return true;
    }
    if (value.is_object() && value.contains("$handle")) {
        int64_t handle = 0;
        if (!fast_read_handle(value.at("$handle"), handle)) return false;
        fast_push_u8(out, 6);
        fast_push_i64(out, handle);
        return true;
    }
    return false;
}
inline bool fast_encode_request(const Json& command, std::string& out) {
    out.clear();
    if (!command.is_object() || !command.contains("op") || !command.at("op").is_string()) return false;
    const std::string op = command.at("op").get<std::string>();
    out.push_back(static_cast<char>(0xB1)); // magic
    out.push_back(static_cast<char>(1));    // version
    if (op == "root") {
        if (!command.contains("name") || !command.at("name").is_string()) return false;
        fast_push_u8(out, 0);
        fast_push_string(out, command.at("name").get<std::string>());
        return true;
    }
    if (op == "release") {
        int64_t handle = 0;
        if (!command.contains("handle") || !fast_read_handle(command.at("handle"), handle)) return false;
        fast_push_u8(out, 1);
        fast_push_i64(out, handle);
        return true;
    }
    int opcode;
    if (op == "new") opcode = 2;
    else if (op == "call") opcode = 3;
    else if (op == "get") opcode = 4;
    else if (op == "set") opcode = 5;
    else return false;
    fast_push_u8(out, static_cast<uint8_t>(opcode));
    if (command.contains("class") && command.at("class").is_string()) {
        fast_push_u8(out, 0);
        fast_push_string(out, command.at("class").get<std::string>());
    } else if (command.contains("target") && command.at("target").is_object()
               && command.at("target").contains("$handle")) {
        int64_t handle = 0;
        if (!fast_read_handle(command.at("target").at("$handle"), handle)) return false;
        fast_push_u8(out, 1);
        fast_push_i64(out, handle);
    } else {
        return false;
    }
    if (opcode != 2) {
        if (!command.contains("member") || !command.at("member").is_string()) return false;
        fast_push_string(out, command.at("member").get<std::string>());
    }
    if (opcode == 2 || opcode == 3) {
        if (!command.contains("args") || !command.at("args").is_array()) return false;
        const Json& args = command.at("args");
        if (args.size() > 65535) return false;
        fast_push_i32(out, static_cast<int32_t>(args.size()));
        for (const auto& arg : args) if (!fast_encode_value(out, arg, 1)) return false;
    } else if (opcode == 5) {
        if (!command.contains("value")) return false;
        if (!fast_encode_value(out, command.at("value"), 1)) return false;
    }
    return true;
}
} // namespace detail

/** Uses exactly the public Java objects documented for JavaScript scripts. */
class Api {
public:
    struct Channel {
        void* user;
        decltype(JcmHostServices::invoke_api) invoke;
        Json request(const Json& command) const {
            /* Depth-indexed reusable buffers: hot calls avoid allocating a
               request string each time, while a REENTRANT call on the same
               thread (poller plane: a service callback nested inside an
               in-flight request) takes the next depth slot — its bytes must
               never overwrite the outer request still being read by Java.
               Each string keeps its own capacity; depth exhaustion falls
               back to a local stack string (always safe). Binary framing
               (magic 0xB1) avoids nlohmann dump + Gson parse on the JVM
               side; uncommon shapes fall back to JSON in the same slot. */
            thread_local std::array<std::string, 16> depth_buffers;
            thread_local int depth = 0;
            std::string fallback_buffer;
            std::string& buffer = depth < static_cast<int>(depth_buffers.size())
                    ? depth_buffers[static_cast<size_t>(depth)] : fallback_buffer;
            struct DepthGuard {
                int& depth;
                ~DepthGuard() { --depth; }
            } guard{depth};
            ++depth;
            buffer.clear();
            if (!detail::fast_encode_request(command, buffer)) {
                buffer = command.dump();
            }
            int32_t size = 0;
            const char* data = invoke(user, buffer.data(),
                    static_cast<int32_t>(buffer.size()), &size);
            if (!data || size < 0) throw std::runtime_error("Native API unavailable");
            Json reply = Json::parse(data, data + size);
            if (reply.contains("error")) throw std::runtime_error("Native API " + command.value("member", command.value("name", command.value("op", "request"))) + ": " + reply["error"].get<std::string>());
            return reply.at("value");
        }
    };

    class Object {
        struct Reference {
            std::shared_ptr<Channel> channel;
            Json value;
            ~Reference() {
                if (value.is_object() && value.contains("$handle")) {
                    try { channel->request({{"op", "release"}, {"handle", value["$handle"]}}); }
                    catch (...) {} // session may already have been disposed
                }
            }
        };
        std::shared_ptr<Reference> reference_;
        Object(std::shared_ptr<Channel> channel, Json value)
            : reference_(new Reference{std::move(channel), std::move(value)}) {}
        friend class Api;
    public:
        Object() = default;
        bool is_null() const { return !reference_ || reference_->value.is_null(); }
        const Json& json() const { static const Json null; return reference_ ? reference_->value : null; }
        template <typename T> T as() const { return json().get<T>(); }
        std::string enum_name() const { return json().at("name").get<std::string>(); }
        Object call(const std::string& member, Json args) const {
            if (is_null()) throw std::runtime_error("Call on null native object");
            return Object(reference_->channel, reference_->channel->request({{"op","call"},{"target",json()},{"member",member},{"args",args}}));
        }
        Object call(const std::string& member, std::initializer_list<Json> args = {}) const {
            return call(member, Json(Json::array_t(args)));
        }
        Object get(const std::string& member) const {
            if (is_null()) throw std::runtime_error("Get on null native object");
            return Object(reference_->channel, reference_->channel->request({{"op","get"},{"target",json()},{"member",member}}));
        }
        void set(const std::string& member, Json value) const {
            if (is_null()) throw std::runtime_error("Set on null native object");
            reference_->channel->request({{"op","set"},{"target",json()},{"member",member},{"value",std::move(value)}});
        }
        void close() const { if (!is_null()) call("close"); }
        friend void to_json(Json& json, const Object& object) { json = object.json(); }
    };

    class Callback {
        struct Holder { std::function<Json(Json)> function; };
        std::unique_ptr<Holder> holder_;
        static const char* run(void* user, const char* parameters, int32_t length, int32_t* size) noexcept {
            auto& holder = *static_cast<Holder*>(user);
            static thread_local std::string result;
            try { result = Json({{"value",holder.function(Json::parse(parameters, parameters + length))}}).dump(); }
            catch (const std::exception& e) { result = Json({{"error",e.what()}}).dump(); }
            catch (...) { result = "{\"error\":\"Unknown native callback exception\"}"; }
            *size = static_cast<int32_t>(result.size());
            return result.data();
        }
    public:
        explicit Callback(std::function<Json(Json)> function) : holder_(new Holder{std::move(function)}) {}
        Callback(Callback&&) = default;
        Callback& operator=(Callback&&) = default;
        Json json() const {
            return {{"$callback", {{"function",std::to_string(reinterpret_cast<uintptr_t>(&run))},
                                  {"user",std::to_string(reinterpret_cast<uintptr_t>(holder_.get()))}}}};
        }
        friend void to_json(Json& json, const Callback& callback) { json = callback.json(); }
    };

    explicit Api(const JcmFrameInput& input) {
        if (input.abi_version < 8 || !input.host || !input.host->invoke_api) throw std::runtime_error("ABI 8 host required");
        channel_ = std::make_shared<Channel>(Channel{input.host->user, input.host->invoke_api});
    }
    Object root(const std::string& name) const { return wrap(channel_->request({{"op","root"},{"name",name}})); }
    Object context() const { return root("context"); }
    Object wrapper() const { return root("wrapper"); }
    Json input() const { return channel_->request({{"op","root"},{"name","SCRIPT_INPUT"}}); }
    Object create(const std::string& type, Json args) const {
        return wrap(channel_->request({{"op","new"},{"class",type},{"args",args}}));
    }
    Object create(const std::string& type, std::initializer_list<Json> args = {}) const {
        return create(type, Json(Json::array_t(args)));
    }
    Object call(const std::string& type, const std::string& member, Json args) const {
        return wrap(channel_->request({{"op","call"},{"class",type},{"member",member},{"args",args}}));
    }
    Object call(const std::string& type, const std::string& member, std::initializer_list<Json> args = {}) const {
        return call(type, member, Json(Json::array_t(args)));
    }
    Object get(const std::string& type, const std::string& member) const {
        return wrap(channel_->request({{"op","get"},{"class",type},{"member",member}}));
    }
    Object wrap(Json value) const { return Object(channel_, std::move(value)); }
private:
    std::shared_ptr<Channel> channel_;
};
} // namespace mtr

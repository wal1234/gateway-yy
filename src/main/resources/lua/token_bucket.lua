-- token_bucket.lua
-- 原子操作：取令牌 + 判断 + 更新过期时间
-- 返回 1 = 允许通过，0 = 限流拒绝
-- 见设计文档 第4.4节

local key = KEYS[1]
local replenish_rate = tonumber(ARGV[1])    -- 令牌补充速率 (个/秒)
local burst_capacity = tonumber(ARGV[2])     -- 桶容量
local requested_tokens = tonumber(ARGV[3])   -- 请求消耗令牌数
local current_time = tonumber(ARGV[4])       -- 当前时间戳 (秒)

local fill_time = burst_capacity / replenish_rate
local ttl = math.floor(fill_time * 2)        -- 过期时间 = 填满时间的 2 倍

local bucket = redis.call("HMGET", key, "tokens", "timestamp")
local tokens = tonumber(bucket[1])
local last_time = tonumber(bucket[2])

-- 初始化
if tokens == nil then
    tokens = burst_capacity
    last_time = current_time
end

-- 计算补充的令牌
local delta = math.max(0, current_time - last_time)
local filled_tokens = math.min(burst_capacity, tokens + delta * replenish_rate)

local allowed = 0
if filled_tokens >= requested_tokens then
    allowed = 1
    filled_tokens = filled_tokens - requested_tokens
end

-- 写回 Redis
redis.call("HMSET", key, "tokens", filled_tokens, "timestamp", current_time)
redis.call("EXPIRE", key, ttl)

return allowed

package com.unify.pairing

import com.unify.protocol.*
import com.unify.security.*
import com.unify.storage.Peer
import org.json.JSONObject

fun invitation(raw: String, override: String = ""): Pair<Peer, String> {
    require(raw.length < 4096)
    val j = JSONObject(raw)
    require(j.getInt("version") == 1 && j.getLong("expires") in now()..now() + 140000)
    val p =
        Peer(
            j.getString("id"),
            j.getString("name"),
            j.getString("os"),
            override.ifBlank { j.getString("host") },
            j.getInt("port"),
            j.getString("cert"),
        )
    val token = j.getString("token")
    require(
        decode(p.id).size == 32 && token.length == 64 && p.port in 1..65534 && p.name.length <= 200
    )
    localAddress(p.host)
    return p to token
}

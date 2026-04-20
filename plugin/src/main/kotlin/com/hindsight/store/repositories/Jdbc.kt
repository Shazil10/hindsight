package com.hindsight.store.repositories

import java.sql.PreparedStatement
import java.sql.ResultSet
import java.sql.Types

internal fun PreparedStatement.setStringOrNull(i: Int, v: String?) {
    if (v == null) setNull(i, Types.VARCHAR) else setString(i, v)
}

internal fun PreparedStatement.setLongOrNull(i: Int, v: Long?) {
    if (v == null) setNull(i, Types.INTEGER) else setLong(i, v)
}

internal fun PreparedStatement.setIntOrNull(i: Int, v: Int?) {
    if (v == null) setNull(i, Types.INTEGER) else setInt(i, v)
}

internal fun PreparedStatement.setBytesOrNull(i: Int, v: ByteArray?) {
    if (v == null) setNull(i, Types.BLOB) else setBytes(i, v)
}

internal fun ResultSet.getLongOrNull(name: String): Long? =
    (getObject(name) as? Number)?.toLong()

internal fun ResultSet.getIntOrNull(name: String): Int? =
    (getObject(name) as? Number)?.toInt()

package com.example

import com.example.data.repository.OperationalRoleMapper
import com.example.data.repository.UserRole
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class OperationalRoleMapperTest {
    @Test fun mapsAllProductionRoles() {
        assertEquals(UserRole.ADMIN, OperationalRoleMapper.map("ADMIN"))
        assertEquals(UserRole.SUPERVISOR, OperationalRoleMapper.map("SUPERVISOR"))
        assertEquals(UserRole.BILLER, OperationalRoleMapper.map("BILLER"))
    }

    @Test fun mappingIsTrimmedAndCaseInsensitive() {
        assertEquals(UserRole.BILLER, OperationalRoleMapper.map(" biller "))
    }

    @Test fun invalidOrMissingRoleIsRejected() {
        assertNull(OperationalRoleMapper.map(null))
        assertNull(OperationalRoleMapper.map(""))
        assertNull(OperationalRoleMapper.map("OWNER"))
    }
}

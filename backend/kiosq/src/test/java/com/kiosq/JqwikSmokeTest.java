package com.kiosq;

import static org.junit.jupiter.api.Assertions.assertEquals;

import net.jqwik.api.ForAll;
import net.jqwik.api.Property;
import org.junit.jupiter.api.Test;

class JqwikSmokeTest {

	@Property(tries = 50)
	void additionIsCommutative(@ForAll long a, @ForAll long b) {
		assertEquals(a + b, b + a);
	}

	@Test
	void jupiterEngineRuns() {
		assertEquals(4, 2 + 2);
	}
}

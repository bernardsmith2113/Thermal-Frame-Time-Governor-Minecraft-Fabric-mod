package dev.thermalgovernor.gui;

import java.io.InputStream;
import java.util.ArrayList;
import java.util.List;

import org.junit.jupiter.api.Test;
import org.objectweb.asm.ClassReader;
import org.objectweb.asm.tree.AbstractInsnNode;
import org.objectweb.asm.tree.ClassNode;
import org.objectweb.asm.tree.MethodInsnNode;
import org.objectweb.asm.tree.MethodNode;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Guards the dashboard lifecycle fix: rendering must never add widgets, because render runs
 * every frame and would otherwise append duplicate buttons forever.
 */
class DashboardScreenSafetyTest {

	private static final List<String> WIDGET_ADDERS = List.of(
			"addDrawableChild", "addDrawable", "addSelectableChild");

	private static ClassNode readScreenClass() throws Exception {
		String resource = "/" + GovernorScreen.class.getName().replace('.', '/') + ".class";
		try (InputStream stream = GovernorScreen.class.getResourceAsStream(resource)) {
			assertNotNull(stream, "compiled GovernorScreen class must be readable");
			ClassNode node = new ClassNode();
			new ClassReader(stream).accept(node, 0);
			return node;
		}
	}

	private static List<String> calledWidgetAdders(MethodNode method) {
		List<String> calls = new ArrayList<>();
		for (AbstractInsnNode instruction : method.instructions) {
			if (instruction instanceof MethodInsnNode call && WIDGET_ADDERS.contains(call.name)) {
				calls.add(call.owner + "." + call.name);
			}
		}
		return calls;
	}

	@Test
	void renderMethodsNeverCreateOrAddWidgets() throws Exception {
		ClassNode node = readScreenClass();
		int renderMethods = 0;
		for (MethodNode method : node.methods) {
			if (method.name.equals("render") || method.name.startsWith("render")
					|| method.name.startsWith("lambda$render")) {
				renderMethods++;
				List<String> calls = calledWidgetAdders(method);
				assertTrue(calls.isEmpty(),
						"render method " + method.name + " must not add widgets: " + calls);
			}
		}
		assertTrue(renderMethods > 0, "expected render methods in GovernorScreen");
	}

	@Test
	void initCreatesDashboardWidgetsOnce() throws Exception {
		ClassNode node = readScreenClass();
		MethodNode init = node.methods.stream()
				.filter(method -> method.name.equals("init"))
				.findFirst()
				.orElse(null);
		assertNotNull(init, "GovernorScreen.init must exist");
		assertFalse(calledWidgetAdders(init).isEmpty(), "init must be the place that adds screen widgets");
	}
}

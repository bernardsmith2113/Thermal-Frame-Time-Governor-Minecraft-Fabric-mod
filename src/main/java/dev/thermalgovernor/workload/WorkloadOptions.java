package dev.thermalgovernor.workload;

import net.minecraft.particle.ParticlesMode;

/** Minimal view of the Minecraft options the governor may change. */
interface WorkloadOptions {
	boolean available();

	int viewDistance();

	void setViewDistance(int value);

	int maxFps();

	void setMaxFps(int value);

	ParticlesMode particles();

	void setParticles(ParticlesMode value);

	double entityDistanceScaling();

	void setEntityDistanceScaling(double value);

	void write();
}

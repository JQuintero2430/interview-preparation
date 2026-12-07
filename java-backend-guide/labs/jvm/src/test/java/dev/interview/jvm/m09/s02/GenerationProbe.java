package dev.interview.jvm.m09.s02;

import java.util.List;

// Child-JVM main for GenerationsTest. Arguments: retained KiB, collections to wait for. Prints one result line.
public final class GenerationProbe {

    private GenerationProbe() {}

    public static void main(String[] args) {
        List<byte[]> retained = GenerationalWorkload.retain(Integer.parseInt(args[0]));
        long oldBefore = Generations.oldGenerationUsed();
        long youngBefore = Generations.youngCollections();
        long fullBefore = Generations.fullCollections();

        GenerationalWorkload.churnUntilCollections(Integer.parseInt(args[1]));

        System.out.println("young=" + (Generations.youngCollections() - youngBefore)
                + " full=" + (Generations.fullCollections() - fullBefore)
                + " promoted=" + (Generations.oldGenerationUsed() - oldBefore)
                + " retained=" + retained.size());
    }
}

package dev.orthlib.verification.mesh;

import java.util.ArrayList;
import java.util.List;

/** Deterministic shared inputs; all generation and validation is outside warm measurements. */
final class MeshData {
    private MeshData() { }

    static MeshKernel.Source source(int faces, int materials, boolean alternate) {
        List<MeshKernel.Material> materialList = new ArrayList<>(materials);
        for (int material = 0; material < materials; material++) {
            double u = (material % 8) / 16.0;
            double v = (material / 8) / 16.0 + (alternate ? 1.0 / 128 : 0);
            int color = 0xc0000000 | ((material * 37 + 43) & 255) << 16
                    | ((material * 71 + 97) & 255) << 8 | ((material * 11 + 193) & 255);
            materialList.add(new MeshKernel.Material(u, v, u + 1.0 / 32, v + 1.0 / 32, color));
        }
        List<MeshKernel.Face> faceList = new ArrayList<>(faces);
        MeshKernel.Direction[] directions = MeshKernel.Direction.values();
        for (int face = 0; face < faces; face++) {
            double inset = (face % 5) / 64.0;
            MeshKernel.Box box = new MeshKernel.Box(inset, inset / 2, inset / 4,
                    1 - inset / 3, 1 - inset / 2, 1 - inset);
            faceList.add(MeshKernel.cuboidFace(box, directions[face % directions.length], face % materials, true));
        }
        return new MeshKernel.Source(faceList, materialList);
    }

    static MeshKernel.Instance instance(int vertices, boolean alternate) {
        float[] ao = new float[vertices];
        int[] light = new int[vertices];
        for (int vertex = 0; vertex < vertices; vertex++) {
            ao[vertex] = (5 + vertex % 4) / 8.0f;
            light[vertex] = (16 * (vertex % 16)) | (16 * ((vertex + 7) % 16)) << 16;
        }
        return new MeshKernel.Instance(-30_000_001, 4096, 30_000_001,
                -30_000_016 + (alternate ? 1 : 0), 4096, 30_000_000,
                alternate ? 0xd373c5a1 : 0xffa3d7b9, ao, light);
    }
}

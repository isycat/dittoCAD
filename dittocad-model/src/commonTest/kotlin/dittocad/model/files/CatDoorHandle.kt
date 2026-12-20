package dittocad.model.files

/** The reference cat door handle: a filleted box shelled open at the top, filleted inside, with a 0.4 mm chamfer round both rims. */
internal const val CAT_DOOR_HANDLE = """
{
    "format": "dittocad",
    "version": 134,
    "parts": [
        {
            "id": "P1",
            "name": "Part 1",
            "features": [
                {
                    "id": "F1",
                    "name": "sketch",
                    "definition": {
                        "kind": "sketch",
                        "sketch": {
                            "points": [
                                {
                                    "id": "P1",
                                    "x": -57.81458485041164,
                                    "y": 29.8669207053622
                                },
                                {
                                    "id": "P2",
                                    "x": 32.18541514958835,
                                    "y": 29.86692070536213
                                },
                                {
                                    "id": "P3",
                                    "x": 32.18541514958835,
                                    "y": -0.1330792946379682
                                },
                                {
                                    "id": "P4",
                                    "x": -57.81458485041164,
                                    "y": -0.1330792946380386
                                }
                            ],
                            "curves": [
                                {
                                    "kind": "line",
                                    "id": "C5",
                                    "start": "P1",
                                    "end": "P2"
                                },
                                {
                                    "kind": "line",
                                    "id": "C6",
                                    "start": "P2",
                                    "end": "P3"
                                },
                                {
                                    "kind": "line",
                                    "id": "C7",
                                    "start": "P3",
                                    "end": "P4"
                                },
                                {
                                    "kind": "line",
                                    "id": "C8",
                                    "start": "P4",
                                    "end": "P1"
                                }
                            ],
                            "constraints": [
                                {
                                    "kind": "horizontal",
                                    "line": "C5"
                                },
                                {
                                    "kind": "vertical",
                                    "line": "C6"
                                },
                                {
                                    "kind": "horizontal",
                                    "line": "C7"
                                },
                                {
                                    "kind": "vertical",
                                    "line": "C8"
                                },
                                {
                                    "kind": "distance",
                                    "a": "P1",
                                    "b": "P2",
                                    "value": "90 mm"
                                },
                                {
                                    "kind": "distance",
                                    "a": "P2",
                                    "b": "P3",
                                    "value": "30 mm"
                                },
                                {
                                    "kind": "coincident",
                                    "a": "P1",
                                    "b": "O"
                                }
                            ],
                            "nextId": 9
                        }
                    },
                    "element": "E1"
                },
                {
                    "id": "F2",
                    "name": "extrusion",
                    "definition": {
                        "kind": "extrude",
                        "profile": {
                            "kind": "sketched",
                            "sketch": "F1",
                            "regions": [
                                "P1+P2+P3+P4"
                            ]
                        },
                        "distance": "20 mm"
                    },
                    "element": "E1",
                    "material": {
                        "base": "#ffffff"
                    },
                    "faceRotations": [
                        {
                            "face": "F2.top",
                            "about": {
                                "kind": "edge",
                                "edge": {
                                    "first": "F2.side0",
                                    "second": "F2.top"
                                }
                            },
                            "angle": "-15 deg"
                        }
                    ],
                    "faceLocations": [
                        {
                            "face": "F2.top",
                            "location": [
                                "0 mm",
                                "0 mm",
                                "-4.000012921 mm"
                            ]
                        }
                    ]
                },
                {
                    "id": "F3",
                    "name": "Fillet",
                    "definition": {
                        "kind": "blend",
                        "edges": [
                            {
                                "first": "F2.side2",
                                "second": "F2.side3"
                            },
                            {
                                "first": "F2.side1",
                                "second": "F2.side2"
                            }
                        ],
                        "size": "12 mm"
                    },
                    "element": "E1"
                },
                {
                    "id": "F4",
                    "name": "Shell",
                    "definition": {
                        "kind": "shell",
                        "thickness": "2 mm",
                        "open": [
                            "F2.top"
                        ]
                    },
                    "element": "E1",
                    "faceRotations": [
                        {
                            "face": "F4.F2.bottom",
                            "about": {
                                "kind": "edge",
                                "edge": {
                                    "first": "F4.F2.bottom",
                                    "second": "F4.F2.side2"
                                }
                            },
                            "angle": "10 deg"
                        },
                        {
                            "face": "F4.F2.bottom",
                            "about": {
                                "kind": "own",
                                "face": "F4.F2.bottom",
                                "which": 0
                            },
                            "angle": "2 deg"
                        }
                    ]
                },
                {
                    "id": "F9",
                    "name": "Fillet 2",
                    "definition": {
                        "kind": "blend",
                        "edges": [
                            {
                                "first": "F4.F2.bottom",
                                "second": "F4.F2.side0"
                            }
                        ],
                        "size": "16 mm"
                    },
                    "element": "E1"
                },
                {
                    "id": "F10",
                    "name": "Fillet 3",
                    "definition": {
                        "kind": "blend",
                        "edges": [],
                        "size": "4 mm",
                        "chains": [
                            {
                                "edges": [
                                    {
                                        "first": "F4.F2.bottom",
                                        "second": "F4.F2.side3"
                                    },
                                    {
                                        "first": "F4.F2.side3",
                                        "second": "F9[F4.F2.bottom|F4.F2.side0]"
                                    },
                                    {
                                        "first": "F4.F2.bottom",
                                        "second": "F4.F3[F2.side2|F2.side3]"
                                    },
                                    {
                                        "first": "F4.F2.bottom",
                                        "second": "F4.F2.side2"
                                    },
                                    {
                                        "first": "F4.F2.bottom",
                                        "second": "F4.F3[F2.side1|F2.side2]"
                                    },
                                    {
                                        "first": "F4.F2.bottom",
                                        "second": "F4.F2.side1"
                                    },
                                    {
                                        "first": "F4.F2.side1",
                                        "second": "F9[F4.F2.bottom|F4.F2.side0]"
                                    }
                                ],
                                "along": "F4.F2.bottom"
                            }
                        ]
                    },
                    "element": "E1"
                },
                {
                    "id": "F11",
                    "name": "Chamfer",
                    "definition": {
                        "kind": "blend",
                        "edges": [],
                        "size": "0.4 mm",
                        "shape": "chamfer",
                        "chains": [
                            {
                                "edges": [
                                    {
                                        "first": "F2.top",
                                        "second": "F3[F2.side1|F2.side2]"
                                    },
                                    {
                                        "first": "F2.side3",
                                        "second": "F2.top"
                                    },
                                    {
                                        "first": "F2.top",
                                        "second": "F3[F2.side2|F2.side3]"
                                    },
                                    {
                                        "first": "F2.side2",
                                        "second": "F2.top"
                                    },
                                    {
                                        "first": "F2.side1",
                                        "second": "F2.top"
                                    }
                                ],
                                "along": "F3[F2.side1|F2.side2]"
                            },
                            {
                                "edges": [
                                    {
                                        "first": "F2.top",
                                        "second": "F4.F3[F2.side1|F2.side2]"
                                    },
                                    {
                                        "first": "F2.top",
                                        "second": "F4.F2.side1"
                                    },
                                    {
                                        "first": "F10[F4.F2.side1|F9[F4.F2.bottom|F4.F2.side0]]",
                                        "second": "F2.top"
                                    },
                                    {
                                        "first": "F2.top",
                                        "second": "F9[F4.F2.bottom|F4.F2.side0]"
                                    },
                                    {
                                        "first": "F10[F4.F2.side3|F9[F4.F2.bottom|F4.F2.side0]]",
                                        "second": "F2.top"
                                    },
                                    {
                                        "first": "F2.top",
                                        "second": "F4.F2.side3"
                                    },
                                    {
                                        "first": "F2.top",
                                        "second": "F4.F3[F2.side2|F2.side3]"
                                    },
                                    {
                                        "first": "F2.top",
                                        "second": "F4.F2.side2"
                                    }
                                ],
                                "along": "F2.top"
                            }
                        ]
                    },
                    "element": "E1"
                }
            ],
            "nextFeature": 12,
            "elements": [
                {
                    "id": "E1",
                    "name": "element 1"
                }
            ],
            "nextElement": 2
        }
    ]
}
"""

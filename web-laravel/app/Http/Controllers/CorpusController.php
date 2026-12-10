<?php

declare(strict_types=1);

namespace App\Http\Controllers;

use App\Services\CorpusRepository;
use Illuminate\Http\Request;
use Illuminate\View\View;
use Throwable;

class CorpusController extends Controller
{
    public function __invoke(Request $request, CorpusRepository $repository): View
    {
        $pairSortField = in_array($request->string('pairSortField', 'es')->value(), ['es', 'gl', 'alignmentCount'], true)
            ? $request->string('pairSortField', 'es')->value()
            : 'es';
        $pairSortDirection = $request->string('pairSortDirection', 'asc')->value() === 'desc' ? 'desc' : 'asc';
        $alignmentSortField = in_array($request->string('alignmentSortField', 'pairEs')->value(), ['pairEs', 'pairGl', 'es', 'gl', 'tense', 'person'], true)
            ? $request->string('alignmentSortField', 'pairEs')->value()
            : 'pairEs';
        $alignmentSortDirection = $request->string('alignmentSortDirection', 'asc')->value() === 'desc' ? 'desc' : 'asc';

        $pairSearch = mb_substr($request->string('pairSearch')->value(), 0, 120, 'UTF-8');
        $alignmentSearch = mb_substr($request->string('alignmentSearch')->value(), 0, 120, 'UTF-8');
        $selectedTense = $request->string('tense', 'ALL')->value();
        $selectedPerson = $request->string('person', 'ALL')->value();
        $selectedPairKey = mb_substr($request->string('selectedPair')->value(), 0, 160, 'UTF-8');

        $errorMessage = '';
        $dataset = null;

        try {
            $dataset = $repository->getDataset();
        } catch (Throwable $throwable) {
            $errorMessage = $throwable->getMessage();
        }

        $visiblePairs = [];
        $matchingPairCount = 0;
        $hiddenPairCount = 0;
        $visibleAlignments = [];
        $matchingAlignmentCount = 0;
        $selectedPair = null;
        $tenseOptions = [];
        $personOptions = [];
        $hiddenCount = 0;
        $missingAlignments = true;

        if ($dataset !== null) {
            $tenseOptions = $dataset['tenseOptions'];
            $personOptions = $dataset['personOptions'];
            $missingAlignments = $dataset['missingAlignments'];

            $result = $repository->query(
                $dataset,
                $pairSearch,
                $alignmentSearch,
                $selectedTense,
                $selectedPerson,
                $selectedPairKey,
                $pairSortField,
                $pairSortDirection,
                $alignmentSortField,
                $alignmentSortDirection,
            );

            $matchingPairCount = $result['matchingPairCount'];
            $visiblePairs = $result['visiblePairs'];
            $hiddenPairCount = $result['hiddenPairCount'];
            $selectedPair = $result['selectedPair'];
            $matchingAlignmentCount = $result['matchingAlignmentCount'];
            $visibleAlignments = $result['visibleAlignments'];
            $hiddenCount = $result['hiddenAlignmentCount'];
        }

        return view('corpus', [
            'dataset' => $dataset,
            'pairs' => $visiblePairs,
            'matchingPairCount' => $matchingPairCount,
            'hiddenPairCount' => $hiddenPairCount,
            'matchingAlignmentCount' => $matchingAlignmentCount,
            'visibleAlignments' => $visibleAlignments,
            'hiddenCount' => $hiddenCount,
            'selectedPair' => $selectedPair,
            'selectedPairKey' => $selectedPairKey,
            'selectedTense' => $selectedTense,
            'selectedPerson' => $selectedPerson,
            'pairSearch' => $pairSearch,
            'alignmentSearch' => $alignmentSearch,
            'pairSortField' => $pairSortField,
            'pairSortDirection' => $pairSortDirection,
            'alignmentSortField' => $alignmentSortField,
            'alignmentSortDirection' => $alignmentSortDirection,
            'tenseOptions' => $tenseOptions,
            'personOptions' => $personOptions,
            'missingAlignments' => $missingAlignments,
            'errorMessage' => $errorMessage,
        ]);
    }
}
